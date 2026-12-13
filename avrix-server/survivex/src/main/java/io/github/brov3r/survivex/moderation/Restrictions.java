package io.github.brov3r.survivex.moderation;

import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.VoiceManager;
import zombie.iso.IsoGridSquare;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistent store and runtime hooks for independent voice and text chat restrictions.
 * <p>
 * Restrictions are keyed by an ASCII-folded username and kept in a SQLite store owned by this
 * feature. The text channel blocks chat through the SurviveX chat mixins, while the voice channel
 * additionally bans the matching online player in the game voice channel. Both channels are stored
 * separately from each other and from the vanilla all-chat mute.
 * <p>
 * The feature also owns the lifecycle of the moderation runtime for warnings, freeze and jail
 * restrictions. That runtime reuses the connection listener and the one-second task registered here,
 * so moderation enforcement does not create a second timer or a second set of event listeners.
 */
public final class Restrictions {

    /**
     * Message key of the notice shown to a jailed player whose normal travel is refused.
     */
    public static final String MSG_JAIL_NOTICE = "mod-jail-notice";

    private static final Logger LOGGER = LoggerFactory.getLogger(Restrictions.class);
    private static final String VOICE_CHANNEL = "voice";
    private static final String TEXT_CHANNEL = "text";
    private static final long MISSING = Long.MIN_VALUE;
    private static final Duration TICK_INTERVAL = Duration.ofSeconds(1);

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS restrictions ("
            + "channel TEXT NOT NULL, "
            + "account TEXT NOT NULL, "
            + "expires_at INTEGER NOT NULL, "
            + "PRIMARY KEY (channel, account))";
    private static final String CREATE_EXPIRY_INDEX =
            "CREATE INDEX IF NOT EXISTS restrictions_expires_at ON restrictions (expires_at)";
    private static final String SELECT_ALL =
            "SELECT channel, account, expires_at FROM restrictions";
    private static final String UPSERT =
            "INSERT OR REPLACE INTO restrictions (channel, account, expires_at) VALUES (?, ?, ?)";
    private static final String DELETE_ONE =
            "DELETE FROM restrictions WHERE channel = ? AND account = ?";
    private static final String DELETE_EXPIRED =
            "DELETE FROM restrictions WHERE channel IN (?, ?) AND expires_at <= ?";
    private static final String SELECT_PAGE = "SELECT account, expires_at FROM restrictions "
            + "WHERE channel = ? AND expires_at > ? ORDER BY account LIMIT ? OFFSET ?";

    private static volatile Restrictions instance;

    private final SqliteDatabase database;
    private final ModerationService moderation;
    private final Map<String, Long> voiceDeadlines = new HashMap<>();
    private final Map<String, Long> textDeadlines = new HashMap<>();
    private final Map<String, Short> ownedVoiceBans = new HashMap<>();
    // Lower bound of the earliest stored deadline; stale values are recomputed when reached.
    private long nextExpiry = Long.MAX_VALUE;
    private ScheduledTask expirationTask;
    private volatile boolean shuttingDown;

    /**
     * Creates a restriction feature over an already opened SQLite store.
     * <p>
     * The schema is created when missing, stored rows are loaded into memory, and expired
     * restrictions are removed immediately so a restarted server starts from a clean state.
     * Construction performs no game calls and can be used before the server is running.
     *
     * @param database open database handle used by this feature
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if schema initialization or loading stored restrictions fails
     */
    public Restrictions(final SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Restriction database cannot be null");
        database.execute(CREATE_TABLE);
        database.execute(CREATE_EXPIRY_INDEX);
        this.moderation = new ModerationService(new ModerationStore(database));
        load();
        try {
            purgeExpired(System.currentTimeMillis());
        } catch (RuntimeException ex) {
            LOGGER.error("Could not remove expired restrictions from the database", ex);
        }
    }

    /**
     * Returns the moderation runtime shared with the warning, freeze and jail commands.
     *
     * @return runtime attached to this restriction feature
     */
    ModerationService moderation() {
        return moderation;
    }

    /**
     * Registers the connection hook, publishes the active instance and starts expiration checks.
     * <p>
     * Repeated calls after a successful start are ignored. Only one set of listener and scheduler
     * registrations is kept per instance.
     *
     * @param owner identity token used to register the listener and the repeating task
     * @throws NullPointerException if {@code owner} is {@code null}
     */
    public void start(final Object owner) {
        Objects.requireNonNull(owner, "Scheduler owner cannot be null");
        synchronized (this) {
            if (expirationTask != null) {
                return;
            }
            EventManager.register(owner, this);
            expirationTask = Scheduler.get().runRepeatingOnTick(owner, Duration.ZERO, TICK_INTERVAL, this::tick);
            instance = this;
            moderation.start();
            applyOnlineVoiceBans();
        }
    }

    /**
     * Detaches the active instance, releases the listener and repeating task, and revokes the
     * voice bans owned by this service while the game runtime is still usable.
     * <p>
     * Persistent restrictions are left untouched. If server shutdown has already started, only
     * the in-memory ownership records are cleared so teardown never calls unloading game natives.
     */
    public void stop() {
        moderation.stop();
        Map<String, Short> snapshot;
        ScheduledTask task;
        synchronized (this) {
            task = expirationTask;
            expirationTask = null;
            boolean active = instance == this;
            if (active) {
                instance = null;
            }
            snapshot = active && !shuttingDown ? new HashMap<>(ownedVoiceBans) : Map.of();
            ownedVoiceBans.clear();
        }
        if (task != null) {
            task.cancel();
        }
        EventManager.unregister(this);
        for (Map.Entry<String, Short> entry : snapshot.entrySet()) {
            if (shuttingDown) {
                break;
            }
            try {
                revokeVoiceBan(entry.getKey(), entry.getValue());
            } catch (RuntimeException | LinkageError ex) {
                LOGGER.warn("Could not revoke the voice restriction of '{}' during stop", entry.getKey(), ex);
            }
        }
    }

    /**
     * Checks whether the active feature instance holds an unexpired text restriction for a username.
     *
     * @param username username to check, matched with ASCII case folding
     * @return {@code true} if text chat from the user must be blocked
     */
    public static boolean isGagged(final String username) {
        Restrictions current = instance;
        return current != null && current.active(username, false, System.currentTimeMillis());
    }

    /**
     * Checks whether the active feature instance holds an unexpired jail sentence for a username.
     * <p>
     * This method is the bridge used by the travel engine. It reads only the cached moderation
     * restriction, so a refused teleport costs neither a database query nor a game call. An expired
     * sentence no longer counts, which means a released player travels again on the next attempt.
     *
     * @param username username to check, matched with ASCII case folding
     * @return {@code true} if normal travel of the account must be refused
     */
    public static boolean isJailed(final String username) {
        Restrictions current = instance;
        return current != null && current.moderation.isJailed(username);
    }

    /**
     * Checks whether the service is currently teleporting the given player for a restriction.
     * <p>
     * This method is the bridge used by the travel store. The origin of a service move is not a
     * player decision, so it must not replace a backtrack point, and the check reads only a scoped
     * marker of the current thread, which costs neither a database query nor a game call.
     *
     * @param player player observed before a teleport, may be {@code null}
     * @return {@code true} if the active moderation service is moving exactly this player
     */
    public static boolean isMoving(final IsoPlayer player) {
        Restrictions current = instance;
        return current != null && ModerationService.isMoving(player);
    }

    /**
     * Sends the text chat block notice to the author of a blocked message attempt.
     * <p>
     * This method is the bridge used by the chat mixins. It only delegates to the active moderation
     * runtime and never changes the stored restriction, so a failed notice cannot repeat or affect
     * the blocking decision.
     *
     * @param username author of the blocked text chat attempt
     */
    public static void notifyGaggedAttempt(final String username) {
        Restrictions current = instance;
        if (current != null) {
            current.moderation.notifyGagged(username);
        }
    }

    /**
     * Stores a restriction deadline for one channel.
     * <p>
     * The database write is executed first with bound parameters, so a failed write leaves the
     * in-memory state unchanged.
     *
     * @param username  target username, normalized to an ASCII-folded account key
     * @param voice     {@code true} for the voice channel, {@code false} for text chat
     * @param expiresAt expiration time in epoch milliseconds; {@link Long#MAX_VALUE} means permanent
     * @return {@code true} if the stored deadline changed
     */
    synchronized boolean set(final String username, final boolean voice, final long expiresAt) {
        String key = normalize(username);
        if (key == null) {
            return false;
        }
        Map<String, Long> deadlines = deadlines(voice);
        boolean changed = deadlines.getOrDefault(key, MISSING) != expiresAt;
        if (changed) {
            store(voice ? VOICE_CHANNEL : TEXT_CHANNEL, key, expiresAt, deadlines);
        }
        if (voice && runtimeActive()) {
            if (expiresAt > System.currentTimeMillis()) {
                IsoPlayer player = Accounts.online(key).orElse(null);
                if (player != null) {
                    applyVoiceBan(key, player);
                }
            } else {
                revokeVoiceBan(key);
            }
        }
        return changed;
    }

    /**
     * Removes a stored restriction for one channel.
     * <p>
     * The database delete is executed first, so a failed delete leaves the in-memory state unchanged.
     *
     * @param username target username, normalized to an ASCII-folded account key
     * @param voice    {@code true} for the voice channel, {@code false} for text chat
     * @return {@code true} if a stored restriction was removed
     */
    synchronized boolean remove(final String username, final boolean voice) {
        String key = normalize(username);
        if (key == null) {
            return false;
        }
        Map<String, Long> deadlines = deadlines(voice);
        boolean removed = deadlines.getOrDefault(key, MISSING) != MISSING;
        if (removed) {
            delete(voice ? VOICE_CHANNEL : TEXT_CHANNEL, key, deadlines);
        }
        if (voice && runtimeActive()) {
            revokeVoiceBan(key);
        }
        return removed;
    }

    /**
     * Tests whether a restriction is unexpired at the given instant.
     * <p>
     * This check uses only the in-memory channel maps and never touches the database.
     *
     * @param username username to check, normalized to an ASCII-folded account key
     * @param voice    {@code true} for the voice channel, {@code false} for text chat
     * @param now      instant to compare against, in epoch milliseconds
     * @return {@code true} if the stored deadline is strictly later than {@code now}
     */
    synchronized boolean active(final String username, final boolean voice, final long now) {
        String key = normalize(username);
        if (key == null) {
            return false;
        }
        long expiresAt = deadlines(voice).getOrDefault(key, MISSING);
        return expiresAt != MISSING && now < expiresAt;
    }

    /**
     * Returns one page of unexpired restrictions of one channel, ordered by account key.
     * <p>
     * The page is read from the database with a bound limit and offset, so listing never loads the
     * whole channel into memory. One extra row is selected to report whether a further page exists,
     * and rows whose deadline is already reached are excluded by the query.
     *
     * @param voice    {@code true} for the voice channel, {@code false} for text chat
     * @param page     one-based page number
     * @param pageSize maximum number of restrictions per page
     * @param now      current time in epoch milliseconds
     * @return page snapshot; the entry list is empty when the requested page does not exist
     */
    synchronized RestrictionPage restrictionPage(final boolean voice, final int page, final int pageSize,
                                                 final long now) {
        int size = Math.max(1, pageSize);
        int requested = Math.max(1, page);
        long offset = (long) (requested - 1) * size;
        List<Restriction> rows = database.query(SELECT_PAGE, Restrictions::readRestriction,
                voice ? VOICE_CHANNEL : TEXT_CHANNEL, now, size + 1, offset);
        boolean more = rows.size() > size;
        return new RestrictionPage(requested, more, more ? List.copyOf(rows.subList(0, size)) : rows);
    }

    /**
     * Removes every expired restriction and revokes voice bans owned by the removed entries.
     * <p>
     * The cached earliest deadline lets normal one-second checks return in constant time. When that
     * bound is reached, stale values caused by extending or removing entries are recomputed without a
     * database write. The database is touched only when at least one in-memory entry has actually
     * expired. The delete is executed before the channel maps are updated, so a failed write leaves
     * both the maps, the cached bound and the voice ownership unchanged for a retry on the next pass.
     *
     * @param now current time in epoch milliseconds
     */
    synchronized void purgeExpired(final long now) {
        if (now < nextExpiry) {
            return;
        }
        List<String> expiredVoice = expiredKeys(voiceDeadlines, now);
        List<String> expiredText = expiredKeys(textDeadlines, now);
        if (expiredVoice.isEmpty() && expiredText.isEmpty()) {
            nextExpiry = earliestExpiry();
            return;
        }
        database.execute(DELETE_EXPIRED, VOICE_CHANNEL, TEXT_CHANNEL, now);
        for (String key : expiredVoice) {
            voiceDeadlines.remove(key);
        }
        for (String key : expiredText) {
            textDeadlines.remove(key);
        }
        nextExpiry = earliestExpiry();
        boolean runtime = runtimeActive();
        for (String key : expiredVoice) {
            if (runtime) {
                revokeVoiceBan(key);
            }
        }
    }

    /**
     * Applies the voice channel restriction and moderation enforcement when a player joins the server.
     *
     * @param player     player that finished connecting
     * @param connection connection that owns the player slot
     */
    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    private synchronized void onPlayerConnected(final IsoPlayer player, final UdpConnection connection) {
        if (player == null || !runtimeActive()) {
            return;
        }
        String username = player.getUsername();
        if (active(username, true, System.currentTimeMillis())) {
            String key = normalize(username);
            if (key != null) {
                applyVoiceBan(key, player);
            }
        }
        moderation.onConnected(player);
    }

    /**
     * Places a newly created character at the anchor of its active jail sentence.
     * <p>
     * The game fires this event for a new character before its profile is saved, therefore the
     * position is stored with the character and a jailed player respawns inside the jail after a
     * death. A lower priority makes this handler run after the spawn placement, and the move is
     * applied directly to the character without a network teleport. The configured jail location
     * wins over the anchor stored with the sentence, matching the periodic enforcement. Nothing is
     * done while the runtime is inactive or the account has no permanent or unexpired sentence, so
     * a regular spawn is never blocked and the sentence itself is not rewritten.
     *
     * @param player newly created character
     * @param square spawn square supplied by single-player game code, {@code null} on the server
     */
    @SubscribeEvent(value = "OnNewGame", priority = -100)
    private synchronized void onNewGame(final IsoPlayer player, final IsoGridSquare square) {
        if (player == null || !runtimeActive()) {
            return;
        }
        Optional<ModerationStore.Location> anchor =
                moderation.activeJailAnchor(player.getUsername(), System.currentTimeMillis());
        if (anchor.isEmpty()) {
            return;
        }
        ModerationStore.Location location = anchor.get();
        player.setX((float) location.x());
        player.setY((float) location.y());
        player.setZ((float) location.z());
    }

    /**
     * Marks the runtime as shutting down so teardown skips game-native voice calls.
     */
    @SubscribeEvent(AvrixEvents.SERVER_STOPPING)
    private void onServerStopping() {
        moderation.shuttingDown();
        synchronized (this) {
            shuttingDown = true;
        }
    }

    /**
     * Reports whether game-side voice operations are safe for this instance.
     * Called while holding this instance monitor.
     *
     * @return {@code true} while this instance is published and shutdown has not started
     */
    private boolean runtimeActive() {
        return instance == this && !shuttingDown;
    }

    /**
     * Runs the periodic voice reconciliation, restriction expiration and moderation enforcement pass
     * while this instance is active.
     */
    private void tick() {
        if (instance != this) {
            return;
        }
        long now = System.currentTimeMillis();
        try {
            reconcileVoiceBans(now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not reconcile voice restrictions", ex);
        }
        try {
            purgeExpired(now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not apply expired restrictions", ex);
        }
        try {
            moderation.tick(now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not enforce moderation restrictions", ex);
        }
    }

    /**
     * Revokes owned voice bans whose stored restriction is no longer active.
     * <p>
     * Runs before the database cleanup, so a failed store write cannot delay native revocation.
     * Ownership is dropped only after a successful revoke or a verified stale session, which
     * lets a failed native call retry on the next tick.
     *
     * @param now current time in epoch milliseconds
     */
    private synchronized void reconcileVoiceBans(final long now) {
        List<String> inactive = new ArrayList<>();
        for (String username : ownedVoiceBans.keySet()) {
            if (!active(username, true, now)) {
                inactive.add(username);
            }
        }
        for (String username : inactive) {
            Short ownedId = ownedVoiceBans.get(username);
            if (ownedId == null) {
                continue;
            }
            try {
                revokeVoiceBan(username, ownedId.shortValue());
            } catch (RuntimeException | LinkageError ex) {
                LOGGER.warn("Could not revoke the expired voice restriction of '{}'; it stays tracked for retry",
                        username, ex);
                continue;
            }
            ownedVoiceBans.remove(username);
        }
    }

    /**
     * Applies stored voice restrictions to players that are already online.
     */
    private synchronized void applyOnlineVoiceBans() {
        if (shuttingDown) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> entry : voiceDeadlines.entrySet()) {
            long expiresAt = entry.getValue();
            if (expiresAt == MISSING || now >= expiresAt) {
                continue;
            }
            IsoPlayer player = Accounts.online(entry.getKey()).orElse(null);
            if (player != null) {
                applyVoiceBan(entry.getKey(), player);
            }
        }
    }

    /**
     * Bans the voice channel of an online player and remembers the owned sanction.
     * <p>
     * The ban is applied only when the player account key matches the owned key, so a
     * case-insensitive lookup cannot ban a different non-ASCII name.
     *
     * @param username normalized username of the target
     * @param player   online player to ban
     */
    private synchronized void applyVoiceBan(final String username, final IsoPlayer player) {
        if (!username.equals(Accounts.key(player.getUsername()))) {
            return;
        }
        short playerId = player.getOnlineID();
        VoiceManager.instance.VMServerBan(playerId, true);
        ownedVoiceBans.put(username, playerId);
    }

    /**
     * Lifts an owned voice ban and drops ownership only after a successful native call or a
     * verified stale session. A failed call keeps the ownership for the next expiration pass.
     *
     * @param username normalized username of the target
     */
    private synchronized void revokeVoiceBan(final String username) {
        Short ownedId = ownedVoiceBans.get(username);
        if (ownedId == null) {
            return;
        }
        try {
            revokeVoiceBan(username, ownedId.shortValue());
        } catch (RuntimeException | LinkageError ex) {
            LOGGER.warn("Could not revoke the voice restriction of '{}'; it stays tracked for retry", username, ex);
            return;
        }
        ownedVoiceBans.remove(username);
    }

    /**
     * Revokes a voice ban for the exact player id it was applied to.
     * <p>
     * Returns normally when the native ban was revoked or the recorded session is stale, so the
     * caller can drop ownership. The ban is skipped when the resolved player account key differs.
     *
     * @param username normalized username of the target
     * @param ownedId  online id recorded when this feature applied the ban
     * @throws RuntimeException if the native voice call fails
     */
    private void revokeVoiceBan(final String username, final short ownedId) {
        IsoPlayer player = Accounts.online(username).orElse(null);
        if (player == null
                || !username.equals(Accounts.key(player.getUsername()))
                || player.getOnlineID() != ownedId) {
            return;
        }
        VoiceManager.instance.VMServerBan(ownedId, false);
    }

    /**
     * Loads stored channel deadlines into the in-memory maps.
     */
    private void load() {
        database.query(SELECT_ALL, row -> {
            String channel = row.getString("channel");
            String account = row.getString("account");
            long expiresAt = row.getLong("expires_at");
            if (VOICE_CHANNEL.equals(channel)) {
                voiceDeadlines.put(account, expiresAt);
                trackExpiry(expiresAt);
            } else if (TEXT_CHANNEL.equals(channel)) {
                textDeadlines.put(account, expiresAt);
                trackExpiry(expiresAt);
            }
            return null;
        });
    }

    /**
     * Writes a deadline with bound parameters and updates memory only after the write succeeds.
     *
     * @param channel   channel section name
     * @param key       normalized username
     * @param expiresAt expiration time in epoch milliseconds
     * @param deadlines channel map updated after a successful write
     */
    private void store(
            final String channel,
            final String key,
            final long expiresAt,
            final Map<String, Long> deadlines
    ) {
        database.execute(UPSERT, channel, key, expiresAt);
        deadlines.put(key, expiresAt);
        trackExpiry(expiresAt);
    }

    /**
     * Deletes one key with bound parameters and updates memory only after the delete succeeds.
     *
     * @param channel   channel section name
     * @param key       normalized username
     * @param deadlines channel map updated after a successful delete
     */
    private void delete(final String channel, final String key, final Map<String, Long> deadlines) {
        database.execute(DELETE_ONE, channel, key);
        deadlines.remove(key);
    }

    /**
     * Returns the in-memory map for a channel.
     *
     * @param voice {@code true} for the voice channel, {@code false} for text chat
     * @return mutable deadline map owned by this instance
     */
    private Map<String, Long> deadlines(final boolean voice) {
        return voice ? voiceDeadlines : textDeadlines;
    }

    /**
     * Collects keys whose stored deadline is already reached.
     *
     * @param deadlines channel deadline map
     * @param now       current time in epoch milliseconds
     * @return normalized keys that must be removed
     */
    private static List<String> expiredKeys(final Map<String, Long> deadlines, final long now) {
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, Long> entry : deadlines.entrySet()) {
            long expiresAt = entry.getValue();
            if (expiresAt != MISSING && expiresAt <= now) {
                keys.add(entry.getKey());
            }
        }
        return keys;
    }

    /**
     * Lowers the cached earliest deadline after a successful write or load.
     *
     * @param expiresAt stored deadline in epoch milliseconds
     */
    private void trackExpiry(final long expiresAt) {
        if (expiresAt != MISSING && expiresAt < nextExpiry) {
            nextExpiry = expiresAt;
        }
    }

    /**
     * Recomputes the earliest stored deadline across both channel maps.
     *
     * @return earliest real deadline, or {@link Long#MAX_VALUE} when no entry expires
     */
    private long earliestExpiry() {
        long earliest = Long.MAX_VALUE;
        for (long deadline : voiceDeadlines.values()) {
            if (deadline != MISSING && deadline < earliest) {
                earliest = deadline;
            }
        }
        for (long deadline : textDeadlines.values()) {
            if (deadline != MISSING && deadline < earliest) {
                earliest = deadline;
            }
        }
        return earliest;
    }

    /**
     * Normalizes a username into a storage key shared with the rest of SurviveX.
     *
     * @param username username from a command or a game player
     * @return trimmed key with only ASCII letters folded, or {@code null} when it is blank
     */
    private static String normalize(final String username) {
        return Accounts.key(username);
    }

    private static Restriction readRestriction(final ResultSet row) throws SQLException {
        return new Restriction(row.getString("account"), row.getLong("expires_at"));
    }

    /**
     * Stored restriction of one channel.
     *
     * @param account   normalized account key
     * @param expiresAt expiration time in epoch milliseconds, or {@link Long#MAX_VALUE} for permanent
     */
    record Restriction(String account, long expiresAt) {
    }

    /**
     * One page of stored restrictions.
     *
     * @param page    requested one-based page number
     * @param more    {@code true} when a following page contains further restrictions
     * @param entries restrictions on the requested page, ordered by account key
     */
    record RestrictionPage(int page, boolean more, List<Restriction> entries) {
    }
}
