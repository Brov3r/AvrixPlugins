package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqlSession;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Counts zombie kills, player kills and deaths per normalized account.
 * <p>
 * The counters live in the {@code players} table owned by {@link HistoryStore}. Every account has
 * one cumulative absolute total that is updated in memory for each kill and death, so no SQL
 * statement runs for a single kill. A repeating task writes the accounts that changed since the
 * last write, and the statement keeps the larger value of the stored and the written counters.
 * Writing absolute totals with {@code MAX} makes a write idempotent: a late batch can never add a
 * kill twice, even when a newer total was already stored by a later write.
 * <p>
 * Zombie kills arrive through {@link #recordZombieKill(IsoGameCharacter, IsoGameCharacter)}, which
 * the server mixin calls after {@link IsoGameCharacter} committed its kill flag. Only an
 * {@link IsoZombie} victim killed by a real player is counted. Player deaths come from
 * {@link AvrixEvents#PLAYER_DEATH_ATTRIBUTED}.
 */
public final class KillCounters {

    private static final Logger LOGGER = LoggerFactory.getLogger(KillCounters.class);

    private static final Duration FLUSH_INTERVAL = Duration.ofSeconds(30);
    private static final Duration DRAIN_TIMEOUT = Duration.ofMillis(2_000L);
    private static final String SELECT_COUNTS = "SELECT account, zombie_kills, player_kills, deaths FROM players "
            + "WHERE zombie_kills > 0 OR player_kills > 0 OR deaths > 0";
    private static final String UPSERT_COUNTS = "INSERT INTO players(account, zombie_kills, player_kills, deaths) "
            + "VALUES(?, ?, ?, ?) ON CONFLICT(account) DO UPDATE SET "
            + "zombie_kills = MAX(players.zombie_kills, excluded.zombie_kills), "
            + "player_kills = MAX(players.player_kills, excluded.player_kills), "
            + "deaths = MAX(players.deaths, excluded.deaths)";

    private static volatile KillCounters active;

    private final SqliteDatabase database;
    private final Object lock = new Object();
    private final Map<String, Counts> cumulative = new LinkedHashMap<>();
    private final Map<String, Counts> dirty = new LinkedHashMap<>();
    private CompletableFuture<Void> pending;
    private Map<String, Counts> pendingValues;
    private ScheduledTask flushTask;
    private boolean seeded;

    /**
     * Creates the counters bound to the database that stores the {@code players} table.
     * <p>
     * The table is not created here: {@link HistoryStore} must be initialized for the same file
     * before this service is started.
     *
     * @param database open SQLite database owned by the plugin
     * @throws NullPointerException if the database is {@code null}
     */
    public KillCounters(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Kill database cannot be null");
    }

    /**
     * Loads the persisted totals, subscribes to player deaths and schedules the batch flush.
     * <p>
     * The counters become visible to the zombie-kill bridge and the changed accounts are written
     * every thirty seconds. The listener is attached to the owner, so the plugin can also detach it
     * with the owner token during shutdown.
     *
     * @param owner registration owner used to detach the listener and the repeating task later
     * @throws NullPointerException if the owner is {@code null}
     */
    public void start(Object owner) {
        Objects.requireNonNull(owner, "Counter owner cannot be null");
        seed();
        active = this;
        EventManager.register(owner, this);
        flushTask = Scheduler.get().runRepeatingOnTick(owner, FLUSH_INTERVAL, FLUSH_INTERVAL, this::flush);
    }

    /**
     * Stops counting, removes the event listener and persists every remaining total.
     * <p>
     * An outstanding write is awaited for a bounded time. Its keys are then added to the final
     * write as well, which is safe because the statement keeps the larger stored value. Calling
     * this method more than once has no additional effect.
     */
    public void stop() {
        ScheduledTask task = flushTask;
        if (task != null) {
            task.cancel();
            flushTask = null;
        }
        EventManager.unregister(this);
        if (active == this) {
            active = null;
        }
        awaitWrites(DRAIN_TIMEOUT);
        Map<String, Counts> batch;
        synchronized (lock) {
            keepOutstanding();
            if (dirty.isEmpty()) {
                return;
            }
            batch = Map.copyOf(dirty);
            dirty.clear();
        }
        try {
            database.inTransaction(session -> {
                writeCounters(session, batch);
                return null;
            });
            LOGGER.debug("Saved kills and deaths of {} account(s) during shutdown", batch.size());
        } catch (RuntimeException ex) {
            restore(batch);
            LOGGER.error("Failed to save kills and deaths of {} account(s) during shutdown", batch.size(), ex);
        }
    }

    /**
     * Counts a committed player death and the player kill of the attacker.
     * <p>
     * The death is always counted for the victim. A player kill is counted for the attacker only
     * when the attacker is an {@link IsoPlayer} that is not an {@link IsoAnimal} and belongs to a
     * different account, so suicides and unattributed deaths count the death only.
     *
     * @param victim player character whose death was committed, or {@code null}
     * @param killer character supplied by the kill operation, or {@code null}
     */
    @SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
    public void onPlayerDeathAttributed(IsoPlayer victim, IsoGameCharacter killer) {
        if (victim == null) {
            return;
        }
        String killerName = killer instanceof IsoPlayer attacker && !(attacker instanceof IsoAnimal)
                ? attacker.getUsername()
                : null;
        countDeath(victim.getUsername(), killerName);
    }

    /**
     * Records a zombie kill for the active counter service.
     * <p>
     * The call is ignored when no service is active, when the victim is not an {@link IsoZombie},
     * or when the attacker is not a real player. Failures are logged and never propagated into the
     * game's kill path.
     *
     * @param victim character whose kill flag was committed, or {@code null}
     * @param killer character supplied by the kill operation, or {@code null}
     */
    public static void recordZombieKill(IsoGameCharacter victim, IsoGameCharacter killer) {
        KillCounters counters = active;
        if (counters == null || !(victim instanceof IsoZombie)) {
            return;
        }
        if (!(killer instanceof IsoPlayer attacker) || attacker instanceof IsoAnimal) {
            return;
        }
        try {
            counters.countZombieKill(attacker.getUsername());
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to count a zombie kill of '{}'", attacker.getUsername(), ex);
        }
    }

    /**
     * Returns the counters of one account.
     * <p>
     * The total already includes every counted kill and death, including the ones that are not
     * written to the database yet, so it never has to add an outstanding batch.
     *
     * @param username account name, normalized with {@link Accounts#key(String)}
     * @return the counters known at the moment of the call, or zero counters for a blank or unknown account
     */
    Counts totals(String username) {
        String key = Accounts.key(username);
        if (key == null) {
            return Counts.ZERO;
        }
        synchronized (lock) {
            return cumulative.getOrDefault(key, Counts.ZERO);
        }
    }

    /**
     * Counts one death and, for an attacker of a different account, one player kill.
     *
     * @param victim account name of the dead player
     * @param killer account name of the attacker, or {@code null} when the death is unattributed
     */
    void countDeath(String victim, String killer) {
        String victimKey = Accounts.key(victim);
        if (victimKey == null) {
            return;
        }
        apply(victimKey, 0L, 0L, 1L);
        String killerKey = Accounts.key(killer);
        if (killerKey != null && !killerKey.equals(victimKey)) {
            apply(killerKey, 0L, 1L, 0L);
        }
    }

    /**
     * Counts one zombie kill for the given account.
     *
     * @param username account name of the attacker, ignored when it is blank
     */
    void countZombieKill(String username) {
        String key = Accounts.key(username);
        if (key != null) {
            apply(key, 1L, 0L, 0L);
        }
    }

    /**
     * Submits the accounts that changed since the last write as one database batch.
     * <p>
     * Only one batch runs at a time; a call is ignored while a previous batch is still in flight,
     * and the changed accounts are picked up by the next call. A failed batch is merged back into
     * the changed accounts and retried by the next flush.
     */
    void flush() {
        submit(false);
    }

    /**
     * Queues the latest counters for a database backup without waiting for a running batch.
     * <p>
     * Unlike {@link #flush()}, this method also writes the rows of a batch that is still in flight,
     * so a later failure of that batch cannot hide its values. The database worker runs queued
     * transactions in submission order, so the rows are written before a later drain barrier.
     * Writing absolute totals with {@code MAX} keeps the overlapping write idempotent. A failed
     * submission is logged, its rows are restored for the next flush, and the returned future fails
     * so the backup worker can reject the snapshot.
     *
     * @return future completed when the checkpoint batch commits, or failed when it cannot be queued
     *         or its transaction fails
     */
    CompletableFuture<Void> checkpointForBackup() {
        return submit(true);
    }

    private CompletableFuture<Void> submit(boolean backup) {
        Map<String, Counts> batch = null;
        CompletableFuture<Void> previous;
        synchronized (lock) {
            if (backup) {
                if (pending != null && !pending.isDone()) {
                    keepOutstanding();
                }
                previous = pending;
                if (previous != null && previous.isDone()) {
                    // A finished batch already restored its failure or committed its values.
                    previous = null;
                    pending = null;
                }
            } else {
                if (pending != null && !pending.isDone()) {
                    return CompletableFuture.completedFuture(null);
                }
                previous = null;
            }
            if (!dirty.isEmpty()) {
                batch = Map.copyOf(dirty);
                dirty.clear();
                pendingValues = batch;
            }
            if (batch == null) {
                return previous == null ? CompletableFuture.completedFuture(null) : previous;
            }
        }
        CompletableFuture<Void> completion = submitBatch(batch, backup);
        synchronized (lock) {
            pending = previous == null ? completion : CompletableFuture.allOf(previous, completion);
        }
        return completion;
    }

    private CompletableFuture<Void> submitBatch(Map<String, Counts> batch, boolean backup) {
        CompletableFuture<Void> submitted;
        try {
            submitted = database.transactionAsync(session -> {
                writeCounters(session, batch);
                return null;
            });
        } catch (RuntimeException ex) {
            synchronized (lock) {
                if (pendingValues == batch) {
                    pendingValues = null;
                }
                mergeDirty(batch);
            }
            if (backup) {
                LOGGER.error("Failed to queue kills and deaths of {} account(s) for a backup",
                        batch.size(), ex);
            } else {
                LOGGER.warn("Failed to submit kills and deaths of {} account(s)", batch.size(), ex);
            }
            return CompletableFuture.failedFuture(ex);
        }
        return submitted.whenComplete((ignored, error) -> finish(batch, error));
    }

    /**
     * Waits until the outstanding batch has finished, including its failure handling.
     *
     * @param timeout maximum time to wait for the outstanding batch
     * @throws NullPointerException if the timeout is {@code null}
     */
    void awaitWrites(Duration timeout) {
        Objects.requireNonNull(timeout, "Timeout cannot be null");
        CompletableFuture<Void> future;
        synchronized (lock) {
            future = pending;
        }
        if (future == null) {
            return;
        }
        try {
            future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            LOGGER.warn("Timed out after {} ms while waiting for kill counter writes", timeout.toMillis());
        } catch (ExecutionException ex) {
            LOGGER.warn("A kill counter batch failed", ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Interrupted while waiting for kill counter writes", ex);
        }
    }

    private void apply(String key, long zombies, long kills, long deaths) {
        Counts delta = new Counts(zombies, kills, deaths);
        synchronized (lock) {
            Counts total = cumulative.getOrDefault(key, Counts.ZERO).plus(delta);
            cumulative.put(key, total);
            dirty.put(key, total);
        }
    }

    private void seed() {
        List<Map.Entry<String, Counts>> rows = database.query(SELECT_COUNTS, row -> Map.entry(
                row.getString(1), new Counts(row.getLong(2), row.getLong(3), row.getLong(4))));
        synchronized (lock) {
            if (seeded) {
                return;
            }
            for (Map.Entry<String, Counts> row : rows) {
                cumulative.put(row.getKey(), row.getValue());
            }
            seeded = true;
        }
    }

    private void finish(Map<String, Counts> batch, Throwable error) {
        synchronized (lock) {
            // Only the batch that is still tracked may clear its values, a newer flush already replaced them.
            if (pendingValues == batch) {
                pendingValues = null;
            }
            if (error != null) {
                mergeDirty(batch);
            }
        }
        if (error != null) {
            LOGGER.warn("Failed to save kills and deaths of {} account(s); retrying at the next flush",
                    batch.size(), error);
        }
    }

    // Caller must hold the lock. The keys of a batch that may still commit are written again, which is
    // safe because the statement keeps the larger total.
    private void keepOutstanding() {
        if (pendingValues != null) {
            mergeDirty(pendingValues);
            pendingValues = null;
        }
    }

    private void restore(Map<String, Counts> batch) {
        synchronized (lock) {
            mergeDirty(batch);
        }
    }

    // Caller must hold the lock. The newer in-memory total always wins, so a late batch cannot lower it.
    private void mergeDirty(Map<String, Counts> batch) {
        for (Map.Entry<String, Counts> entry : batch.entrySet()) {
            dirty.merge(entry.getKey(), entry.getValue(), Counts::max);
        }
    }

    private static void writeCounters(SqlSession session, Map<String, Counts> batch) {
        PlayerBatches.write(session, UPSERT_COUNTS, batch.entrySet(), entry -> {
            Counts counts = entry.getValue();
            return new Object[]{entry.getKey(), counts.zombies(), counts.kills(), counts.deaths()};
        });
    }

    /**
     * Immutable kill and death counters of one account.
     *
     * @param zombies number of zombie kills
     * @param kills   number of player kills
     * @param deaths  number of deaths
     */
    record Counts(long zombies, long kills, long deaths) {

        /**
         * Counters of an account without recorded kills or deaths.
         */
        static final Counts ZERO = new Counts(0L, 0L, 0L);

        /**
         * Adds another counter snapshot to this one.
         *
         * @param other counters to add
         * @return the sum of both snapshots
         */
        Counts plus(Counts other) {
            return new Counts(zombies + other.zombies, kills + other.kills, deaths + other.deaths);
        }

        /**
         * Keeps the larger value of every counter of both snapshots.
         *
         * @param other counters to compare with
         * @return the component-wise maximum of both snapshots
         */
        Counts max(Counts other) {
            return new Counts(
                    Math.max(zombies, other.zombies),
                    Math.max(kills, other.kills),
                    Math.max(deaths, other.deaths));
        }
    }
}
