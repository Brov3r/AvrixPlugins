package com.avrix.api.utils;

import com.avrix.api.config.ConfigManager;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.ModerationActionUtils.ModerationResult;
import com.avrix.api.utils.TemporarySanctionStore.Entry;
import com.avrix.api.utils.TemporarySanctionStore.Key;
import com.avrix.api.utils.TemporarySanctionStore.Kind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;
import zombie.core.znet.SteamUtils;
import zombie.network.GameServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Time-limited bans and chat mutes with automatic expiration.
 * <p>
 * Sanctions are stored per server and world and processed on the server tick.
 * Temporary bans affect admission independently of the game's database bans and roles.
 * Natural expiration is published as {@link TemporarySanctionExpired} only after persisted removal.
 * Server mutations should run on the game thread.
 */
public final class TemporaryModerationUtils {

    private static final Logger LOGGER = LoggerFactory.getLogger(TemporaryModerationUtils.class);

    private static final Object SCHEDULER_OWNER = new Object();
    private static final Duration EXPIRATION_INTERVAL = Duration.ofSeconds(1);
    private static final Map<UdpConnection, ConnectionMute> CONNECTION_MUTES = new IdentityHashMap<>();
    private static final Map<IsoPlayer, Key> UNCONNECTED_MUTES = new IdentityHashMap<>();
    private static Map<Key, Entry> entries = Map.of();
    private static Path activeFile;
    private static boolean stateReadable;
    private static boolean restorePending;
    private static boolean running;
    private static Instant pendingExpiration;
    private static ScheduledTask expeditedExpiration;

    private TemporaryModerationUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Temporarily bans a user.
     *
     * @param username target username
     * @param reason   ban reason
     * @param duration ban duration
     * @return result of the initial ban action
     */
    public static ModerationResult banPlayer(String username, String reason, Duration duration) {
        return ban(Kind.USER, username, reason, duration);
    }

    /**
     * Temporarily bans a user after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param username target username
     * @param reason   ban reason
     * @param duration ban duration
     * @return result of the initial ban action
     */
    public static ModerationResult banPlayer(
            IsoPlayer actor, String username, String reason, Duration duration
    ) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banPlayer(username, reason, duration)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes a temporary ban before its natural expiration.
     *
     * @param username target username
     * @return result of the unban action
     */
    public static ModerationResult unbanPlayer(String username) {
        return unban(Kind.USER, username);
    }

    /**
     * Temporarily bans a SteamID.
     *
     * @param steamId  unsigned SteamID64 string
     * @param reason   ban reason
     * @param duration ban duration
     * @return result of the initial ban action
     */
    public static ModerationResult banSteamId(String steamId, String reason, Duration duration) {
        return ban(Kind.STEAM, steamId, reason, duration);
    }

    /**
     * Temporarily bans a SteamID after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param steamId  unsigned SteamID64 string
     * @param reason   ban reason
     * @param duration ban duration
     * @return result of the initial ban action
     */
    public static ModerationResult banSteamId(
            IsoPlayer actor, String steamId, String reason, Duration duration
    ) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banSteamId(steamId, reason, duration)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes a temporary SteamID ban before its natural expiration.
     *
     * @param steamId unsigned SteamID64 string
     * @return result of the unban action
     */
    public static ModerationResult unbanSteamId(String steamId) {
        return unban(Kind.STEAM, steamId);
    }

    /**
     * Temporarily bans an IP address.
     *
     * @param ip       IP address
     * @param reason   ban reason
     * @param duration ban duration
     * @return result of the initial ban action
     */
    public static ModerationResult banIp(String ip, String reason, Duration duration) {
        return ban(Kind.IP, ip, reason, duration);
    }

    /**
     * Temporarily bans an IP address after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param ip       IP address
     * @param reason   ban reason
     * @param duration ban duration
     * @return result of the initial ban action
     */
    public static ModerationResult banIp(IsoPlayer actor, String ip, String reason, Duration duration) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banIp(ip, reason, duration)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes a temporary IP ban before its natural expiration.
     *
     * @param ip IP address
     * @return result of the unban action
     */
    public static ModerationResult unbanIp(String ip) {
        return unban(Kind.IP, ip);
    }

    /**
     * Temporarily mutes all chat for a player.
     * The deadline must still be active when the persisted sanction is applied to the player.
     *
     * @param player   target player
     * @param duration mute duration
     * @return {@code true} if the mute was applied
     */
    public static boolean mutePlayer(IsoPlayer player, Duration duration) {
        return mutePlayer(player, duration, Instant::now);
    }

    static synchronized boolean mutePlayer(IsoPlayer player, Duration duration, Supplier<Instant> clock) {
        Instant expires = expiration(duration, clock);
        if (!GameServer.server || player == null || expires == null || !ensureState()) {
            return false;
        }
        Key key = key(Kind.MUTE, player.getUsername());
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        if (key == null || (connection == null && (running || !PlayerLookupUtils.isOnline(player)))
                || (connection != null && !containsSlot(connection, player))) {
            return false;
        }
        Map<Key, Entry> previous = entries;
        Map<Key, Entry> updated = new LinkedHashMap<>(entries);
        updated.put(key, new Entry(expires, ""));
        if (!commit(updated, () -> clock.get().isBefore(expires))) {
            return false;
        }

        Instant appliedAt = clock.get();
        if (!appliedAt.isBefore(expires)) {
            // A rename can finish after the deadline even though the forced write finished in time.
            if (!commit(previous)) {
                entries = previous;
                restorePending = true;
            }
            return false;
        }
        if (connection != null) {
            refreshMute(connection, appliedAt, false, null);
        } else if (!player.isAllChatMuted()) {
            UNCONNECTED_MUTES.put(player, key);
            player.setAllChatMuted(true);
        }
        ModerationEventDispatch.temporary(key, true, expires);
        return true;
    }

    /**
     * Temporarily mutes all chat for a player after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param player   target player
     * @param duration mute duration
     * @return {@code true} if the actor is allowed and the mute was applied
     */
    public static boolean mutePlayer(IsoPlayer actor, IsoPlayer player, Duration duration) {
        return PermissionsManager.hasCapability(actor, Capability.CanModifyPlayerStatsInThePlayerStatsUI)
                && mutePlayer(player, duration);
    }

    /**
     * Removes a temporary mute before its natural expiration.
     *
     * @param player target player
     * @return {@code true} if the player was unmuted
     */
    public static boolean unmutePlayer(IsoPlayer player) {
        return player != null && unmutePlayer(player.getUsername());
    }

    /**
     * Removes a temporary mute by username.
     *
     * @param username target username
     * @return {@code true} if a tracked temporary mute was removed
     */
    public static synchronized boolean unmutePlayer(String username) {
        Key key = key(Kind.MUTE, username);
        if (!GameServer.server || key == null || !ensureState()) {
            return false;
        }
        Entry previous = entries.get(key);
        if (previous == null || !commitEntry(key, null)) {
            return false;
        }
        refreshMutes(Instant.now());
        ModerationEventDispatch.temporary(key, false, previous.expiresAt());
        return true;
    }

    /**
     * Returns the expiration time of an active temporary ban.
     *
     * @param username target username
     * @return expiration instant, or empty when the user has no tracked temporary ban
     */
    public static Optional<Instant> getBanExpiration(String username) {
        return getExpiration(Kind.USER, username);
    }

    /**
     * Returns the expiration time of an active temporary mute.
     *
     * @param username target username
     * @return expiration instant, or empty when the user has no tracked temporary mute
     */
    public static Optional<Instant> getMuteExpiration(String username) {
        return getExpiration(Kind.MUTE, username);
    }

    /**
     * Returns the expiration time of an active temporary SteamID ban.
     *
     * @param steamId unsigned SteamID64 string
     * @return expiration instant, or empty when the SteamID has no tracked temporary ban
     */
    public static Optional<Instant> getSteamBanExpiration(String steamId) {
        return getExpiration(Kind.STEAM, steamId);
    }

    /**
     * Returns the expiration time of an active temporary IP ban.
     *
     * @param ip IP address
     * @return expiration instant, or empty when the IP has no tracked temporary ban
     */
    public static Optional<Instant> getIpBanExpiration(String ip) {
        return getExpiration(Kind.IP, ip);
    }

    /**
     * Checks whether a user has an active temporary ban entry.
     *
     * @param username target username
     * @return {@code true} if the ban has not expired
     */
    public static boolean isTemporarilyBanned(String username) {
        return getBanExpiration(username).isPresent();
    }

    /**
     * Checks whether a user has an active temporary mute entry.
     *
     * @param username target username
     * @return {@code true} if the mute has not expired
     */
    public static boolean isTemporarilyMuted(String username) {
        return getMuteExpiration(username).isPresent();
    }

    /**
     * Checks whether a SteamID has an active temporary ban entry.
     *
     * @param steamId unsigned SteamID64 string
     * @return {@code true} if the ban has not expired
     */
    public static boolean isTemporarilySteamBanned(String steamId) {
        return getSteamBanExpiration(steamId).isPresent();
    }

    /**
     * Checks whether an IP has an active temporary ban entry.
     *
     * @param ip IP address
     * @return {@code true} if the ban has not expired
     */
    public static boolean isTemporarilyIpBanned(String ip) {
        return getIpBanExpiration(ip).isPresent();
    }

    /**
     * Loads the current world's sanctions and schedules expiration from the server lifecycle hook.
     */
    public static synchronized void startServer() {
        if (running || !GameServer.server) {
            return;
        }
        ensureState();
        Path legacy = ConfigManager.resolvePath("avrix-api", "temporary-moderation.properties");
        if (Files.exists(legacy)) {
            LOGGER.warn("Legacy sanctions at '{}' have no ownership or world metadata and require manual review",
                    legacy);
        }
        Scheduler.get().runRepeatingOnTick(SCHEDULER_OWNER, Duration.ZERO, EXPIRATION_INTERVAL,
                TemporaryModerationUtils::tick);
        running = true;
    }

    /**
     * Cancels expiration processing and releases in-memory state when the runtime stops.
     */
    public static synchronized void shutdown() {
        if (running) {
            Scheduler.get().cancelAll(SCHEDULER_OWNER);
        }
        running = false;
        if (restorePending) {
            commit(entries);
        }
        releaseMutes();
        entries = Map.of();
        activeFile = null;
        stateReadable = false;
        restorePending = false;
        pendingExpiration = null;
        expeditedExpiration = null;
    }

    /**
     * Checks admission from the server connection lifecycle hook.
     *
     * @param connection connection with resolved login identifiers
     * @param username account name for the connecting slot
     * @return ban reason, or empty when no temporary ban applies
     */
    public static synchronized Optional<String> admissionRejection(UdpConnection connection, String username) {
        if (!running || connection == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        Entry usernameBan = activeAccountEntry(Kind.USER, username, now, true);
        if (usernameBan != null) {
            return Optional.of(usernameBan.reason());
        }
        if (!SteamUtils.isSteamModeEnabled()) {
            return Optional.ofNullable(activeEntry(key(Kind.IP, connection.getIP()), now, true)).map(Entry::reason);
        }
        Entry steamBan = activeEntry(key(Kind.STEAM, Long.toUnsignedString(connection.getSteamId())), now, true);
        return Optional.ofNullable(steamBan != null
                ? steamBan : activeEntry(key(Kind.STEAM, Long.toUnsignedString(connection.getOwnerId())), now, true))
                .map(Entry::reason);
    }

    /**
     * Updates the all-chat flag when a server player slot is added or removed.
     *
     * @param connection connection whose slot membership changed
     */
    public static synchronized void onSlotsChanged(UdpConnection connection) {
        if (running && connection != null) {
            refreshMute(connection, Instant.now(), true, null);
        }
    }

    static synchronized void updatePermanentMute(IsoPlayer player, boolean muted, UdpConnection connection) {
        boolean priorPermanent = player.isAllChatMuted() && !UNCONNECTED_MUTES.containsKey(player);
        UNCONNECTED_MUTES.remove(player);
        if (connection != null) {
            ConnectionMute state = CONNECTION_MUTES.get(connection);
            if (state == null) {
                boolean previousFlag = connection.isAllChatMuted();
                boolean external = previousFlag && !ModerationActionUtils.hasMutedSlot(connection, player);
                state = new ConnectionMute(external, previousFlag);
                CONNECTION_MUTES.put(connection, state);
            }
            state.presented.putIfAbsent(player, player.isAllChatMuted());
        }
        player.setAllChatMuted(muted);
        if (connection != null) {
            refreshMute(connection, Instant.now(), false, player);
        }
        if (priorPermanent != muted) {
            ModerationEventDispatch.mute(player.getUsername(), muted, null);
        }
    }

    static synchronized void enqueueExpired(Instant now) {
        // Keep only the cutoff. The scheduled pass evaluates current entries, including renewals.
        pendingExpiration = now;
    }

    static void processPendingTasks() {
        List<TemporarySanctionExpired> expired;
        synchronized (TemporaryModerationUtils.class) {
            Instant cutoff = pendingExpiration;
            pendingExpiration = null;
            expired = cutoff == null ? List.of() : expireTrackedSanctions(cutoff);
        }
        queueNotifications(expired);
    }

    static void processExpired(Instant now) {
        List<TemporarySanctionExpired> expired;
        synchronized (TemporaryModerationUtils.class) {
            expired = expireTrackedSanctions(now);
        }
        queueNotifications(expired);
    }

    private static List<TemporarySanctionExpired> expireTrackedSanctions(Instant now) {
        List<TemporarySanctionExpired> expired = List.of();
        if (stateReadable && entries.values().stream().anyMatch(entry -> !entry.isActive(now))) {
            Map<Key, Entry> previous = entries;
            Map<Key, Entry> remaining = new LinkedHashMap<>(previous);
            remaining.values().removeIf(entry -> !entry.isActive(now));
            if (commit(remaining) && EventManager.hasListeners(AvrixEvents.TEMPORARY_SANCTION_EXPIRED)) {
                Instant processedAt = Instant.now();
                expired = new ArrayList<>(previous.size() - remaining.size());
                for (Map.Entry<Key, Entry> record : previous.entrySet()) {
                    if (!remaining.containsKey(record.getKey())) {
                        expired.add(TemporarySanctionExpired.from(
                                record.getKey(), record.getValue().expiresAt(), processedAt));
                    }
                }
            }
        } else if (restorePending) {
            commit(entries);
        }
        // Expiration follows the durable timestamp even when cleaning up the file fails.
        try {
            refreshMutes(now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not refresh temporary mutes after checking expiration", ex);
        }
        return expired;
    }

    private static void publishExpirations(List<TemporarySanctionExpired> expired) {
        for (TemporarySanctionExpired context : expired) {
            EventManager.publish(AvrixEvents.TEMPORARY_SANCTION_EXPIRED, context);
        }
    }

    private static void queueNotifications(List<TemporarySanctionExpired> expired) {
        if (!expired.isEmpty()) {
            Scheduler.get().runNextTick(SCHEDULER_OWNER, () -> publishExpirations(expired));
        }
    }

    private static void tick() {
        List<TemporarySanctionExpired> expired;
        synchronized (TemporaryModerationUtils.class) {
            if (expeditedExpiration != null) {
                expeditedExpiration.cancel();
                expeditedExpiration = null;
            }
            if (!running || !ensureState()) {
                return;
            }
            expired = expireTrackedSanctions(Instant.now());
        }
        publishExpirations(expired);
    }

    private static void requestExpiration() {
        if (expeditedExpiration == null) {
            // Login hooks may observe an expired record before the periodic pass.
            try {
                expeditedExpiration = Scheduler.get().runNextTick(SCHEDULER_OWNER, TemporaryModerationUtils::tick);
            } catch (RejectedExecutionException ex) {
                LOGGER.debug("Could not request an expedited expiration pass during shutdown", ex);
            }
        }
    }

    private static synchronized ModerationResult ban(Kind kind, String target, String reason, Duration duration) {
        Instant expires = expiration(duration);
        Key key = key(kind, target);
        if (expires == null || key == null) {
            return ModerationResult.failure("Invalid ban target or duration");
        }
        if (!running || !GameServer.server || !ensureState()) {
            return ModerationResult.failure("Temporary moderation is unavailable");
        }
        String rejection = ModerationActionUtils.validateBan(kind, target.strip());
        if (rejection != null) {
            return ModerationResult.failure(rejection);
        }
        Entry entry = new Entry(expires, reason == null ? "" : reason.strip());
        if (!commitEntry(key, entry)) {
            return ModerationResult.failure("Could not save temporary ban");
        }
        if (entry.isActive(Instant.now())) {
            ModerationActionUtils.disconnectBannedSessions(kind, key.target(), entry.reason());
        }
        ModerationEventDispatch.temporary(key, true, entry.expiresAt());
        return ModerationResult.success("Temporary ban set for " + target.strip());
    }

    private static synchronized ModerationResult unban(Kind kind, String target) {
        Key key = key(kind, target);
        if (!GameServer.server || key == null || !ensureState()) {
            return ModerationResult.failure("No owned temporary ban for this target");
        }
        Entry previous = entries.get(key);
        if (previous == null) {
            return ModerationResult.failure("No owned temporary ban for this target");
        }
        if (!commitEntry(key, null)) {
            return ModerationResult.failure("Could not save removal of temporary ban");
        }
        ModerationEventDispatch.temporary(key, false, previous.expiresAt());
        return ModerationResult.success("Temporary ban removed for " + target.strip());
    }

    private static void refreshMutes(Instant now) {
        UNCONNECTED_MUTES.entrySet().removeIf(record -> {
            Entry entry = entries.get(record.getValue());
            if (entry != null && entry.isActive(now)) {
                return false;
            }
            record.getKey().setAllChatMuted(false);
            return true;
        });
        Iterator<Map.Entry<UdpConnection, ConnectionMute>> tracked = CONNECTION_MUTES.entrySet().iterator();
        while (tracked.hasNext()) {
            Map.Entry<UdpConnection, ConnectionMute> record = tracked.next();
            if (reconcileMute(record.getKey(), record.getValue(), now, false, null) == null) {
                tracked.remove();
            }
        }
    }

    private static void releaseMutes() {
        UNCONNECTED_MUTES.keySet().forEach(player -> player.setAllChatMuted(false));
        UNCONNECTED_MUTES.clear();
        CONNECTION_MUTES.forEach((connection, state) -> reconcileMute(connection, state, null, false, null));
        CONNECTION_MUTES.clear();
    }

    private static void refreshMute(UdpConnection connection, Instant now, boolean expedite, IsoPlayer changed) {
        ConnectionMute state = reconcileMute(connection, CONNECTION_MUTES.get(connection), now, expedite, changed);
        if (state == null) {
            CONNECTION_MUTES.remove(connection);
        } else {
            CONNECTION_MUTES.put(connection, state);
        }
    }

    private static ConnectionMute reconcileMute(
            UdpConnection connection, ConnectionMute state, Instant now, boolean expedite, IsoPlayer changed
    ) {
        if (connection.players == null) {
            return null;
        }
        boolean oldFlag = connection.isAllChatMuted();
        int personalMutes = 0;
        boolean nativeMute = false;
        int first = -1;
        int mutedSlot = -1;
        IsoPlayer[] slots = connection.players;
        for (int index = 0; index < slots.length; index++) {
            IsoPlayer player = slots[index];
            if (player == null) {
                continue;
            }
            if (first < 0) {
                first = index;
            }
            boolean permanent = player.isAllChatMuted();
            nativeMute |= permanent;
            boolean temporary = now != null
                    && activeAccountEntry(Kind.MUTE, player.getUsername(), now, expedite) != null;
            if (permanent || temporary) {
                personalMutes |= 1 << index;
                mutedSlot = index;
            }
        }
        if (state == null && !oldFlag && mutedSlot < 0 && changed == null) {
            return null;
        }
        if (state == null) {
            state = new ConnectionMute(oldFlag && !nativeMute, oldFlag);
        } else if (oldFlag != state.projected) {
            // An unaccounted change can only be observed when the game's shared bit actually changes.
            state.external = oldFlag && !nativeMute;
        }
        boolean effective = state.external || mutedSlot >= 0;
        state.projected = effective;
        if (oldFlag != effective) {
            connection.setAllChatMuted(effective);
        }
        if (first < 0) {
            return null;
        }
        int representative = mutedSlot >= 0 ? mutedSlot : first;
        boolean forceAggregate = oldFlag != effective || (expedite && effective);
        boolean allSent = syncMuteProjection(connection, state, changed, personalMutes, representative,
                effective, forceAggregate);
        return effective || !allSent ? state : null;
    }

    private static boolean syncMuteProjection(
            UdpConnection connection, ConnectionMute state, IsoPlayer changed, int personalMutes,
            int representative, boolean effective, boolean forceAggregate
    ) {
        boolean sendAggregate = state.aggregatePending || forceAggregate;
        boolean allSent = true;
        state.presented.keySet().removeIf(player -> !containsSlot(connection, player));
        IsoPlayer[] slots = connection.players;
        for (int index = 0; index < slots.length; index++) {
            IsoPlayer player = slots[index];
            if (player == null) {
                continue;
            }
            boolean personal = (personalMutes & (1 << index)) != 0;
            boolean desired = index == representative ? effective : personal;
            boolean dirty = player == changed
                    || state.presented.getOrDefault(player, player.isAllChatMuted()) != desired;
            if (index == representative) {
                sendAggregate |= dirty;
            } else if (dirty) {
                boolean sent = reportMute(state, connection, player, desired);
                allSent &= sent;
                sendAggregate |= sent;
            }
        }
        // 42.23 stores the mute flag per IsoPlayer, so the representative slot must carry the connection aggregate.
        state.aggregatePending = sendAggregate && !reportMute(state, connection, slots[representative], effective);
        return allSent && !state.aggregatePending;
    }

    private static boolean reportMute(ConnectionMute state, UdpConnection connection, IsoPlayer player, boolean muted) {
        if (!ModerationActionUtils.syncPlayerStats(player, connection, muted)) {
            return false;
        }
        state.presented.put(player, muted);
        return true;
    }

    private static boolean containsSlot(UdpConnection connection, IsoPlayer target) {
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player == target) {
                    return true;
                }
            }
        }
        return false;
    }

    private static synchronized Optional<Instant> getExpiration(Kind kind, String target) {
        Entry entry = activeEntry(kind, target, Instant.now());
        return entry == null ? Optional.empty() : Optional.of(entry.expiresAt());
    }

    private static Entry activeEntry(Kind kind, String target, Instant now) {
        return activeEntry(key(kind, target), now, false);
    }

    private static Entry activeAccountEntry(Kind kind, String target, Instant now, boolean expedite) {
        if (entries.isEmpty()) {
            return null;
        }
        String identity = ModerationActionUtils.accountKey(target);
        return identity == null ? null : activeEntry(new Key(kind, identity), now, expedite);
    }

    private static Entry activeEntry(Key key, Instant now, boolean expedite) {
        Entry entry = key == null ? null : entries.get(key);
        if (entry == null || entry.isActive(now)) {
            return entry;
        }
        if (expedite) {
            requestExpiration();
        }
        return null;
    }

    private static Key key(Kind kind, String target) {
        String normalized = TemporarySanctionStore.canonicalTarget(kind, target);
        return normalized == null ? null : new Key(kind, normalized);
    }

    private static Instant expiration(Duration duration) {
        return expiration(duration, Instant::now);
    }

    private static Instant expiration(Duration duration, Supplier<Instant> clock) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            return null;
        }
        try {
            return clock.get().plus(duration);
        } catch (DateTimeException | ArithmeticException ex) {
            LOGGER.debug("Temporary moderation duration is out of range", ex);
            return null;
        }
    }

    private static boolean ensureState() {
        Path file = stateFile();
        if (!file.equals(activeFile)) {
            if (restorePending) {
                commit(entries);
            }
            entries = Map.of();
            releaseMutes();
            stateReadable = false;
            restorePending = false;
            activeFile = file;
        }
        if (!stateReadable) {
            try {
                entries = TemporarySanctionStore.read(file);
                stateReadable = true;
            } catch (IOException | RuntimeException ex) {
                LOGGER.error("Could not load temporary moderation state from '{}'", file, ex);
            }
        }
        return stateReadable;
    }

    static Path stateFile() {
        String scope = GameServer.serverName + '\0' + Core.gameSaveWorld();
        UUID id = UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8));
        return ConfigManager.resolvePath("avrix-api", "temporary-moderation-" + id + ".properties");
    }

    private static boolean commitEntry(Key key, Entry entry) {
        Map<Key, Entry> updated = new LinkedHashMap<>(entries);
        if (entry == null) {
            updated.remove(key);
        } else {
            updated.put(key, entry);
        }
        return commit(updated);
    }

    private static boolean commit(Map<Key, Entry> updated) {
        return commit(updated, () -> true);
    }

    private static boolean commit(Map<Key, Entry> updated, BooleanSupplier readyToReplace) {
        try {
            if (!TemporarySanctionStore.write(activeFile, updated, readyToReplace)) {
                return false;
            }
            entries = updated;
            restorePending = false;
            return true;
        } catch (IOException | RuntimeException ex) {
            LOGGER.error("Could not save temporary moderation state to '{}'", activeFile, ex);
            return false;
        }
    }

    private static final class ConnectionMute {
        private final Map<IsoPlayer, Boolean> presented = new IdentityHashMap<>();
        private boolean external;
        private boolean projected;
        private boolean aggregatePending;

        private ConnectionMute(boolean external, boolean projected) {
            this.external = external;
            this.projected = projected;
        }
    }
}
