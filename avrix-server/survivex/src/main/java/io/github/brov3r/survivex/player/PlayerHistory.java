package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.SafehouseUtils;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.iso.areas.SafeHouse;
import zombie.network.IConnection;
import zombie.network.ServerOptions;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * Provides the player-history commands and tracks their persisted data.
 * <p>
 * The {@code lastdeath}, {@code playtime}, {@code seen} and {@code safehouse} commands are
 * registered through the shared command book. Death positions, last logout times and
 * cumulative online time are stored in the plugin SQLite database, so they survive restarts
 * and can be read again after a world reload.
 */
public final class PlayerHistory {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerHistory.class);

    private static final Duration CHECKPOINT_INTERVAL = Duration.ofSeconds(60);
    private static final long DRAIN_TIMEOUT_MILLIS = 2_000L;
    private static final String OTHERS_PERMISSION = "survivex.playtime.others";
    private static final String LASTDEATH_PERMISSION = "survivex.lastdeath";
    private static final String PLAYTIME_PERMISSION = "survivex.playtime";
    private static final String SEEN_PERMISSION = "survivex.seen";
    private static final String SAFEHOUSE_PERMISSION = "survivex.safehouse";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss")
            .withLocale(Locale.ROOT)
            .withZone(ZoneId.systemDefault());

    private final HistoryStore store;
    private final LongSupplier clock;
    private final Object writeLock = new Object();
    private final Map<String, Long> dirty = new LinkedHashMap<>();
    private final Map<CompletableFuture<Void>, Map<String, Long>> pending = new LinkedHashMap<>();
    private CommandBook book;
    private Sessions sessions;
    private ScheduledTask checkpointTask;
    private volatile KillCounters counters;

    /**
     * Creates a player-history service bound to the given database.
     *
     * @param database open SQLite database owned by the plugin
     * @throws NullPointerException if the database is {@code null}
     */
    public PlayerHistory(SqliteDatabase database) {
        this(database, System::nanoTime);
    }

    /**
     * Creates a player-history service with an explicit monotonic clock.
     * <p>
     * The clock is used for the online-session tracker; production uses the system nano clock.
     *
     * @param database open SQLite database owned by the plugin
     * @param clock    monotonic clock returning nanoseconds, never decreasing
     * @throws NullPointerException if the database or the clock is {@code null}
     */
    PlayerHistory(SqliteDatabase database, LongSupplier clock) {
        this.store = new HistoryStore(Objects.requireNonNull(database, "History database cannot be null"));
        this.clock = Objects.requireNonNull(clock, "Clock cannot be null");
    }

    /**
     * Registers the history commands and event listeners.
     * <p>
     * The commands and listeners are attached to the owner of the command book. Stored playtime is
     * loaded once, and a repeating task flushes the running online sessions every minute.
     *
     * @param book command book that owns the registered commands and messages
     * @throws NullPointerException if the book or its owner is {@code null}
     */
    public void start(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Object eventOwner = Objects.requireNonNull(book.owner(), "Command book owner cannot be null");

        this.book = book;
        Sessions current = new Sessions(clock);
        current.restore(toNanos(store.loadPlaytimes()));
        this.sessions = current;

        Map<String, String> messages = defaults();
        book.messages(messages);
        book.add("lastdeath", "deathpos,ld", messages.get("history-usage-lastdeath"), LASTDEATH_PERMISSION, 0,
                this::lastDeath);
        book.add("playtime", "onlinehours,pt", messages.get("history-usage-playtime"), PLAYTIME_PERMISSION, 0,
                this::playtime);
        book.add("seen", "lastseen", messages.get("history-usage-seen"), SEEN_PERMISSION, 0, this::seen);
        book.add("safehouse", "sh,shelter", messages.get("history-usage-safehouse"), SAFEHOUSE_PERMISSION, 0,
                this::safehouse);

        EventManager.register(eventOwner, this);
        this.checkpointTask = Scheduler.get().runRepeatingOnTick(
                eventOwner, CHECKPOINT_INTERVAL, CHECKPOINT_INTERVAL, this::flush
        );
    }

    /**
     * Stops the checkpoint task, removes event listeners and drains pending playtime writes.
     * <p>
     * The method waits for accepted asynchronous writes and persists the remaining dirty accounts
     * synchronously, so the database can be closed afterwards. Calling this method more than once
     * has no additional effect.
     */
    public void stop() {
        ScheduledTask task = checkpointTask;
        if (task != null) {
            task.cancel();
            checkpointTask = null;
        }
        EventManager.unregister(this);
        drain();
        book = null;
        sessions = null;
        counters = null;
    }

    /**
     * Queues the latest playtime and counter values for a database backup.
     * <p>
     * The method is intended for the game thread and only submits writes; it never waits for them.
     * The active sessions are checkpointed, and the pending and dirty playtime rows are merged by
     * their maximum value into one batch, so an in-flight write cannot hide a later value. The kill
     * and death counters queue their changed and outstanding rows in the same way. The backup worker
     * must wait for the returned future before {@code VACUUM INTO} starts, so every checkpoint write
     * has committed.
     * <p>
     * The returned future fails when the checkpoint itself cannot be queued or when one of its
     * transactions fails, so the worker can reject the backup instead of silently using a stale
     * snapshot. A failed batch is still restored for the next flush.
     *
     * @param counters kill counters of the same database
     * @return future completed when the checkpoint writes commit, or failed when they cannot be queued
     *         or a queued transaction fails
     * @throws NullPointerException if the counters are {@code null}
     */
    public CompletableFuture<Void> checkpointForBackup(KillCounters counters) {
        Objects.requireNonNull(counters, "Kill counters cannot be null");
        CompletableFuture<Void> playtime = checkpointPlaytime();
        CompletableFuture<Void> killCounters = counters.checkpointForBackup();
        return CompletableFuture.allOf(playtime, killCounters);
    }

    private CompletableFuture<Void> checkpointPlaytime() {
        Sessions current = sessions;
        Map<String, Long> active = current == null ? Map.<String, Long>of() : current.checkpointActive();
        Map<String, Long> batch = null;
        List<CompletableFuture<Void>> outstanding = new ArrayList<>();
        synchronized (writeLock) {
            mergeNanos(dirty, active);
            for (Map<String, Long> values : pending.values()) {
                mergeSeconds(dirty, values);
            }
            for (CompletableFuture<Void> future : pending.keySet()) {
                if (!future.isDone()) {
                    outstanding.add(future);
                }
            }
            if (!dirty.isEmpty()) {
                batch = Map.copyOf(dirty);
                dirty.clear();
            }
        }
        if (batch != null) {
            outstanding.add(submit(batch));
        }
        return combine(outstanding);
    }

    private static CompletableFuture<Void> combine(List<CompletableFuture<Void>> futures) {
        if (futures.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        if (futures.size() == 1) {
            return futures.getFirst();
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0]));
    }

    /**
     * Returns the total playtime of an account, including the running session when it is online.
     * <p>
     * The username is normalized with {@link Accounts#key(String)} before the lookup. The result is
     * read from the in-memory totals loaded at startup; before {@link #start(CommandBook)} it is read
     * from the database.
     *
     * @param username account name to query
     * @return total playtime in whole seconds, or zero when the account is unknown or has no time
     */
    public long playtimeSeconds(String username) {
        Sessions current = sessions;
        if (current != null) {
            return TimeUnit.NANOSECONDS.toSeconds(Math.max(0L, current.totalNanos(username)));
        }
        String key = Accounts.key(username);
        return key == null ? 0L : Math.max(0L, store.playtimeSeconds(key));
    }

    /**
     * Binds the kill counters used for the per-session deltas.
     * <p>
     * The counters are created after the history service in the plugin startup order, so the
     * statistics commands bind them once they are available. Connections observed before the binding
     * keep a zero baseline and therefore report no delta.
     *
     * @param counters kill counters of the same database
     * @throws NullPointerException if the counters are {@code null}
     */
    void bindCounters(KillCounters counters) {
        this.counters = Objects.requireNonNull(counters, "Kill counters cannot be null");
    }

    /**
     * Starts or extends the online session of an account.
     * <p>
     * The first slot of an account opens a session with the current kill and death totals as its
     * baseline. Another slot of an already running session only adds a slot, so reconnect
     * notifications for the same login cannot reset the session start or its deltas.
     *
     * @param username account name reported by the connection
     */
    void connected(String username) {
        Sessions current = sessions;
        if (current == null) {
            return;
        }
        KillCounters counter = counters;
        KillCounters.Counts baseline = counter == null ? KillCounters.Counts.ZERO : counter.totals(username);
        current.connect(username, baseline.zombies(), baseline.kills(), baseline.deaths());
    }

    /**
     * Releases one online slot of an account and persists the account on its last disconnect.
     * <p>
     * The session ends only when no slot of the account remains. A disconnect without a matching
     * connect is ignored.
     *
     * @param username account name reported by the connection
     */
    void disconnected(String username) {
        Sessions current = sessions;
        if (current == null) {
            return;
        }
        String key = Accounts.key(username);
        if (key == null || !current.isActive(key)) {
            return;
        }
        current.disconnect(key);
        if (!current.isActive(key)) {
            flushAccount(key);
        }
    }

    /**
     * Returns the running session of an account with the deltas counted since its login.
     * <p>
     * The duration and the kill and death deltas are read from the session tracker and the shared
     * live counters, so unflushed kills are included. A disconnected account has no running session.
     *
     * @param username account name to query
     * @return session duration and counter deltas, or empty when the account has no online slot
     */
    Optional<SessionData> session(String username) {
        Sessions current = sessions;
        if (current == null) {
            return Optional.empty();
        }
        Optional<Sessions.Session> running = current.session(username);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        Sessions.Session session = running.get();
        KillCounters counter = counters;
        KillCounters.Counts now = counter == null ? KillCounters.Counts.ZERO : counter.totals(username);
        return Optional.of(new SessionData(session.nanos(),
                Math.max(0L, now.zombies() - session.zombies()),
                Math.max(0L, now.kills() - session.kills()),
                Math.max(0L, now.deaths() - session.deaths())));
    }

    /**
     * Stores the position and time of a committed player death.
     *
     * @param victim player character whose death was committed
     * @param killer character supplied by the kill operation, or {@code null}
     */
    @SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
    public void onPlayerDeathAttributed(IsoPlayer victim, IsoGameCharacter killer) {
        if (victim == null) {
            return;
        }
        String key = Accounts.key(victim.getUsername());
        if (key == null) {
            return;
        }
        long time = System.currentTimeMillis();
        try {
            store.saveDeath(key, time, victim.getX(), victim.getY(), victim.getZ());
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to store the last death of {}", key, ex);
        }
    }

    /**
     * Starts counting online time for a connected player.
     *
     * @param player     player that finished connecting, or {@code null}
     * @param connection connection that owns the player slot, or {@code null}
     */
    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    public void onPlayerConnected(IsoPlayer player, UdpConnection connection) {
        if (player != null) {
            connected(player.getUsername());
        }
    }

    /**
     * Stops counting online time for a disconnected player and persists that account only.
     *
     * @param player     player being disconnected, or {@code null}
     * @param connection connection associated with the player slot, or {@code null}
     */
    @SubscribeEvent(AvrixEvents.PLAYER_DISCONNECT)
    public void onPlayerDisconnected(IsoPlayer player, IConnection connection) {
        if (player != null) {
            disconnected(player.getUsername());
        }
    }

    /**
     * Remembers the logout time of an account before the connection releases its players.
     *
     * @param connection connection being cleaned up, or {@code null}
     * @param reason     disconnect description supplied by the game, or {@code null}
     */
    @SubscribeEvent(AvrixEvents.CLIENT_DISCONNECT)
    public void onClientDisconnected(UdpConnection connection, String reason) {
        rememberLogout(connection);
    }

    private String lastDeath(CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("lastdeath");
        }
        String key = Accounts.key(player.getUsername());
        if (key == null) {
            return text("failed");
        }
        Optional<HistoryStore.Death> stored;
        try {
            stored = store.lastDeath(key);
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to read the last death of {}", key, ex);
            return text("failed");
        }
        if (stored.isEmpty()) {
            return text("history-lastdeath-none");
        }
        HistoryStore.Death death = stored.get();
        return text("history-lastdeath", formatPosition(death.x(), death.y(), death.z()),
                formatTimestamp(death.time()));
    }

    private String playtime(CommandContext context) {
        Sessions current = sessions;
        if (current == null) {
            return text("failed");
        }
        String requested = context.getString(0, null);
        if (requested == null) {
            IsoPlayer player = context.player();
            if (player == null) {
                return text("player-only");
            }
            String key = Accounts.key(player.getUsername());
            if (key == null) {
                return text("failed");
            }
            return text("history-playtime-self", formatDuration(current.totalNanos(key)));
        }
        if (context.length() > 1) {
            return book.usage("playtime");
        }
        String target = Accounts.key(requested);
        if (target == null) {
            return book.usage("playtime");
        }
        IsoPlayer sender = context.player();
        boolean self = sender != null && target.equals(Accounts.key(sender.getUsername()));
        if (!self && !book.allowed(context, OTHERS_PERMISSION)) {
            return text("denied");
        }
        if (!hasPlaytime(target)) {
            return text("not-found", requested.strip());
        }
        return text("history-playtime-other", requested.strip(), formatDuration(current.totalNanos(target)));
    }

    private String seen(CommandContext context) {
        if (context.length() != 1) {
            return book.usage("seen");
        }
        String requested = context.getString(0, "").strip();
        if (requested.isEmpty()) {
            return book.usage("seen");
        }
        Optional<IsoPlayer> online = Accounts.online(requested);
        if (online.isPresent()) {
            IsoPlayer player = online.get();
            String name = player.getUsername();
            return text("history-seen-online", name == null || name.isBlank() ? requested : name.strip());
        }
        String key = Accounts.key(requested);
        if (key == null) {
            return text("not-found", requested);
        }
        Optional<Long> lastSeen;
        try {
            lastSeen = store.lastSeen(key);
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to read the last seen time of {}", key, ex);
            return text("failed");
        }
        if (lastSeen.isEmpty()) {
            return text("not-found", requested);
        }
        return text("history-seen-offline", requested, formatTimestamp(lastSeen.get()));
    }

    private String safehouse(CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return text("player-only");
        }
        if (context.length() > 1) {
            return book.usage("safehouse");
        }
        String mode = context.getString(0, "info").strip().toLowerCase(Locale.ROOT);
        if (!"info".equals(mode) && !"members".equals(mode)) {
            return book.usage("safehouse");
        }
        if (safehousesDisabled()) {
            return text("history-safehouse-disabled");
        }
        SafeHouse safehouse = SafehouseUtils.getForPlayer(player);
        if (safehouse == null) {
            return text("history-safehouse-none");
        }
        return "members".equals(mode) ? safehouseMembers(safehouse) : safehouseInfo(safehouse);
    }

    private String safehouseInfo(SafeHouse safehouse) {
        String title = safehouse.getTitle();
        Object titleValue = title == null || title.isBlank()
                ? book.fragment("history-safehouse-untitled")
                : title.strip();
        String ownerName = safehouse.getOwner();
        Object ownerValue = ownerName == null || ownerName.isBlank()
                ? book.fragment("history-safehouse-unknown")
                : ownerName.strip();
        List<String> players = safehouse.getPlayers();
        int members = players == null ? 0 : players.size();
        return text("history-safehouse-info", titleValue, ownerValue,
                Integer.toString(members), expiration(safehouse));
    }

    private String safehouseMembers(SafeHouse safehouse) {
        List<String> players = safehouse.getPlayers();
        List<String> names = new ArrayList<>();
        String ownerName = safehouse.getOwner();
        if (ownerName != null && !ownerName.isBlank()) {
            names.add(ownerName.strip());
        }
        if (players != null) {
            for (String playerName : players) {
                String name = playerName == null ? null : playerName.strip();
                if (name != null && !name.isBlank() && !names.contains(name)) {
                    names.add(name);
                }
            }
        }
        if (names.isEmpty()) {
            return text("history-safehouse-members", "0", book.fragment("history-safehouse-no-members"));
        }
        return text("history-safehouse-members", Integer.toString(names.size()), String.join(", ", names));
    }

    private Object expiration(SafeHouse safehouse) {
        int hours = ServerOptions.instance.safeHouseRemovalTime.getValue();
        if (hours <= 0) {
            return book.fragment("history-safehouse-expiration-never");
        }
        long expiresAt = safehouse.getLastVisited() + TimeUnit.HOURS.toMillis(hours);
        if (expiresAt <= System.currentTimeMillis()) {
            return book.fragment("history-safehouse-expiration-expired");
        }
        return formatTimestamp(expiresAt);
    }

    private static boolean safehousesDisabled() {
        ServerOptions options = ServerOptions.instance;
        return options != null
                && !options.playerSafehouse.getValue()
                && !options.adminSafehouse.getValue();
    }

    private void rememberLogout(UdpConnection connection) {
        if (connection == null) {
            return;
        }
        Set<String> keys = new LinkedHashSet<>();
        addAccount(keys, connection.getUserName());
        IsoPlayer[] players = connection.players;
        if (players != null) {
            for (IsoPlayer player : players) {
                if (player != null) {
                    addAccount(keys, player.getUsername());
                }
            }
        }
        if (keys.isEmpty()) {
            return;
        }
        try {
            store.saveLastSeen(keys, System.currentTimeMillis());
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to store the last seen time of {} account(s)", keys.size(), ex);
        }
    }

    private boolean hasPlaytime(String key) {
        Sessions current = sessions;
        if (current == null) {
            return false;
        }
        return current.isActive(key) || current.totalNanos(key) > 0L;
    }

    private void flush() {
        Sessions current = sessions;
        if (current == null) {
            return;
        }
        enqueue(current.checkpointActive());
        submitDirty();
    }

    private void flushAccount(String key) {
        Sessions current = sessions;
        if (current == null) {
            return;
        }
        long seconds = TimeUnit.NANOSECONDS.toSeconds(Math.max(0L, current.totalNanos(key)));
        synchronized (writeLock) {
            dirty.remove(key);
        }
        submit(Map.of(key, Math.max(0L, seconds)));
    }

    private void drain() {
        Sessions current = sessions;
        if (current == null) {
            return;
        }
        enqueue(current.checkpointActive());
        awaitPending();
        Map<String, Long> batch;
        synchronized (writeLock) {
            if (dirty.isEmpty()) {
                return;
            }
            batch = Map.copyOf(dirty);
            dirty.clear();
        }
        try {
            store.savePlaytimesNow(batch);
            LOGGER.debug("Saved playtime of {} account(s) before shutdown", batch.size());
        } catch (RuntimeException ex) {
            restoreDirty(batch);
            LOGGER.error("Failed to save playtime of {} account(s) during shutdown", batch.size(), ex);
        }
    }

    private void enqueue(Map<String, Long> nanos) {
        if (nanos.isEmpty()) {
            return;
        }
        synchronized (writeLock) {
            mergeNanos(dirty, nanos);
        }
    }

    private static void mergeNanos(Map<String, Long> target, Map<String, Long> nanos) {
        for (Map.Entry<String, Long> entry : nanos.entrySet()) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(Math.max(0L, entry.getValue()));
            target.merge(entry.getKey(), seconds, Math::max);
        }
    }

    private static void mergeSeconds(Map<String, Long> target, Map<String, Long> seconds) {
        for (Map.Entry<String, Long> entry : seconds.entrySet()) {
            target.merge(entry.getKey(), Math.max(0L, entry.getValue()), Math::max);
        }
    }

    private CompletableFuture<Void> submitDirty() {
        Map<String, Long> batch;
        synchronized (writeLock) {
            if (dirty.isEmpty()) {
                return CompletableFuture.completedFuture(null);
            }
            batch = Map.copyOf(dirty);
            dirty.clear();
        }
        return submit(batch);
    }

    private CompletableFuture<Void> submit(Map<String, Long> batch) {
        if (batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> future;
        try {
            future = store.savePlaytimes(batch);
        } catch (RuntimeException ex) {
            restoreDirty(batch);
            LOGGER.warn("Failed to submit playtime of {} account(s); retrying at the next checkpoint",
                    batch.size(), ex);
            return CompletableFuture.failedFuture(ex);
        }
        synchronized (writeLock) {
            pending.put(future, batch);
        }
        CompletableFuture<Void> tracked = future.whenComplete((ignored, error) -> {
            synchronized (writeLock) {
                pending.remove(future);
                if (error != null) {
                    mergeDirty(batch);
                }
            }
            if (error != null) {
                LOGGER.warn("Failed to save playtime of {} account(s); retrying at the next checkpoint",
                        batch.size(), error);
            }
        });
        return tracked;
    }

    private void awaitPending() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DRAIN_TIMEOUT_MILLIS);
        while (true) {
            Map<CompletableFuture<Void>, Map<String, Long>> snapshot;
            synchronized (writeLock) {
                if (pending.isEmpty()) {
                    return;
                }
                snapshot = Map.copyOf(pending);
            }
            for (Map.Entry<CompletableFuture<Void>, Map<String, Long>> entry : snapshot.entrySet()) {
                boolean completed = false;
                long remaining = deadline - System.nanoTime();
                if (remaining > 0L) {
                    try {
                        entry.getKey().get(remaining, TimeUnit.NANOSECONDS);
                        completed = true;
                    } catch (TimeoutException ex) {
                        LOGGER.warn("Timed out while waiting for playtime writes during shutdown");
                    } catch (ExecutionException ex) {
                        LOGGER.warn("Playtime write failed during shutdown", ex.getCause());
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        LOGGER.warn("Interrupted while waiting for playtime writes during shutdown", ex);
                    }
                }
                synchronized (writeLock) {
                    pending.remove(entry.getKey());
                    if (!completed) {
                        mergeDirty(entry.getValue());
                    }
                }
                if (System.nanoTime() >= deadline) {
                    abandonPending();
                    return;
                }
            }
        }
    }

    private void abandonPending() {
        synchronized (writeLock) {
            for (Map<String, Long> batch : pending.values()) {
                mergeDirty(batch);
            }
            pending.clear();
        }
    }

    private void restoreDirty(Map<String, Long> batch) {
        synchronized (writeLock) {
            mergeDirty(batch);
        }
    }

    // Caller must hold writeLock so pending removal and dirty restoration are visible atomically.
    private void mergeDirty(Map<String, Long> batch) {
        for (Map.Entry<String, Long> entry : batch.entrySet()) {
            dirty.merge(entry.getKey(), Math.max(0L, entry.getValue()), Math::max);
        }
    }

    private String text(String key, Object... values) {
        return book.text(key, values);
    }

    private static void addAccount(Set<String> keys, String name) {
        String key = Accounts.key(name);
        if (key != null) {
            keys.add(key);
        }
    }

    private static Map<String, Long> toNanos(Map<String, Long> seconds) {
        Map<String, Long> nanos = new LinkedHashMap<>(seconds.size());
        for (Map.Entry<String, Long> entry : seconds.entrySet()) {
            nanos.put(entry.getKey(), TimeUnit.SECONDS.toNanos(Math.max(0L, entry.getValue())));
        }
        return nanos;
    }

    private static String formatPosition(float x, float y, float z) {
        return String.format(Locale.ROOT, "x=%.1f, y=%.1f, z=%.1f", x, y, z);
    }

    private Object formatTimestamp(long epochMillis) {
        if (epochMillis <= 0L) {
            return book.fragment("history-time-unknown");
        }
        return TIMESTAMP.format(Instant.ofEpochMilli(epochMillis));
    }

    /**
     * Running session of one account with the activity counted since its login.
     *
     * @param nanos   elapsed online time of the running session in nanoseconds
     * @param zombies zombie kills since the login
     * @param kills   player kills since the login
     * @param deaths  deaths since the login
     */
    record SessionData(long nanos, long zombies, long kills, long deaths) {
    }

    /**
     * Formats a duration in nanoseconds as a compact human-readable string.
     *
     * @param nanos duration in nanoseconds, negative values are treated as zero
     * @return duration formatted as hours and minutes, minutes and seconds, or seconds
     */
    static String formatDuration(long nanos) {
        long totalSeconds = TimeUnit.NANOSECONDS.toSeconds(Math.max(0L, nanos));
        long hours = totalSeconds / 3600L;
        long minutes = totalSeconds % 3600L / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return hours + "h " + minutes + "m";
        }
        if (minutes > 0L) {
            return minutes + "m " + seconds + "s";
        }
        return seconds + "s";
    }

    private static Map<String, String> defaults() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("history-usage-lastdeath", "lastdeath");
        messages.put("history-usage-playtime", "playtime [user]");
        messages.put("history-usage-seen", "seen <user>");
        messages.put("history-usage-safehouse", "safehouse [info|members]");
        messages.put("history-lastdeath-none", "You have no recorded death.");
        messages.put("history-lastdeath", "Last death: {0} at {1}.");
        messages.put("history-playtime-self", "Your total playtime: {0}.");
        messages.put("history-playtime-other", "{0} total playtime: {1}.");
        messages.put("history-seen-online", "{0} is online now.");
        messages.put("history-seen-offline", "{0} was last seen {1}.");
        messages.put("history-safehouse-disabled", "Safehouses are disabled on this server.");
        messages.put("history-safehouse-none", "You are not a member of any safehouse.");
        messages.put("history-safehouse-info",
                "Safehouse '{0}' owned by {1}. Members: {2}. Estimated expiration: {3}.");
        messages.put("history-safehouse-members", "Safehouse members ({0}): {1}.");
        messages.put("history-safehouse-no-members", "none");
        messages.put("history-safehouse-untitled", "(untitled)");
        messages.put("history-safehouse-unknown", "unknown");
        messages.put("history-safehouse-expiration-never", "never");
        messages.put("history-safehouse-expiration-expired", "expired");
        messages.put("history-time-unknown", "unknown");
        return messages;
    }
}
