package io.github.brov3r.survivex.moderation;

import com.avrix.api.utils.TeleportUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.core.ImportantAreaManager;
import zombie.iso.IsoWorld;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Runtime of the moderation warnings, freeze and jail features.
 * <p>
 * The service derives its lifecycle from {@link Restrictions}: it is started and stopped together with
 * that feature and uses its existing one-second tick, so no additional timer or event listener is
 * registered. Expiration checks use the in-memory deadlines of the store, and every enforced
 * restriction is re-applied by moving the player back to the anchor with the Avrix teleport utility.
 * A jail takes precedence over a freeze: jailing a frozen player lifts the freeze, and a jailed
 * player cannot be frozen.
 */
final class ModerationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModerationService.class);

    private static final ScopedValue<IsoPlayer> MOVING = ScopedValue.newInstance();

    static final String MSG_FREEZE_NOTICE = "mod-freeze-notice";
    static final String MSG_FREEZE_EXPIRED = "mod-freeze-expired";
    static final String MSG_FREEZE_LIFTED = "mod-freeze-lifted";
    static final String MSG_JAIL_NOTICE = Restrictions.MSG_JAIL_NOTICE;
    static final String MSG_JAIL_EXPIRED = "mod-jail-expired";
    static final String MSG_JAIL_RELEASE = "mod-jail-release";
    static final String MSG_GAG_BLOCKED = "mod-gag-blocked";

    private static final double DEFAULT_JAIL_RADIUS = 8.0D;
    private static final double DEFAULT_FREEZE_RADIUS = 1.0D;
    private static final double MINIMUM_JAIL_RADIUS = 1.0D;
    private static final double MAXIMUM_JAIL_RADIUS = 128.0D;
    private static final double MINIMUM_FREEZE_RADIUS = 0.5D;
    private static final double MAXIMUM_FREEZE_RADIUS = 16.0D;
    private static final double FLOOR_TOLERANCE = 0.5D;

    private final ModerationStore store;
    private volatile CommandBook book;
    private volatile double configuredJailRadius = DEFAULT_JAIL_RADIUS;
    private volatile double freezeRadius = DEFAULT_FREEZE_RADIUS;
    private volatile boolean active;
    private volatile boolean shuttingDown;

    /**
     * Creates the moderation runtime over an opened database.
     *
     * @param store persistent moderation store used by this runtime
     * @throws NullPointerException if {@code store} is {@code null}
     */
    ModerationService(final ModerationStore store) {
        this.store = Objects.requireNonNull(store, "Moderation store cannot be null");
    }

    /**
     * Attaches the command book used for localized target notices and reads the enforcement radii.
     *
     * @param commandBook shared command book that owns the configured messages
     * @throws NullPointerException if {@code commandBook} is {@code null}
     */
    void attach(final CommandBook commandBook) {
        this.book = Objects.requireNonNull(commandBook, "Command book cannot be null");
        this.configuredJailRadius = setting("jail-radius", DEFAULT_JAIL_RADIUS,
                MINIMUM_JAIL_RADIUS, MAXIMUM_JAIL_RADIUS);
        this.freezeRadius = setting("freeze-radius", DEFAULT_FREEZE_RADIUS,
                MINIMUM_FREEZE_RADIUS, MAXIMUM_FREEZE_RADIUS);
    }

    /**
     * Marks the runtime as active. It is called from the owning {@link Restrictions#start(Object)}.
     */
    void start() {
        active = true;
        shuttingDown = false;
    }

    /**
     * Marks the runtime as inactive. Persistent restrictions are kept for the next server start.
     */
    void stop() {
        active = false;
    }

    /**
     * Marks the runtime as shutting down so no game-native operation runs while the server unloads.
     */
    void shuttingDown() {
        shuttingDown = true;
    }

    /**
     * Applies active restrictions or pending jail release points to a player that just connected.
     *
     * @param player player that finished connecting
     */
    void onConnected(final IsoPlayer player) {
        if (player == null || !active || shuttingDown) {
            return;
        }
        long now = System.currentTimeMillis();
        expire(ModerationStore.Kind.FREEZE, now);
        expire(ModerationStore.Kind.JAIL, now);
        String key = Accounts.key(player.getUsername());
        if (key == null || player.isDead()) {
            return;
        }
        Optional<ModerationStore.Sanction> jail = activeRestriction(ModerationStore.Kind.JAIL, key, now);
        if (jail.isPresent()) {
            enforceJail(player, jail.get());
            send(player, MSG_JAIL_NOTICE);
            return;
        }
        Optional<ModerationStore.Sanction> freeze = activeRestriction(ModerationStore.Kind.FREEZE, key, now);
        if (freeze.isPresent()) {
            enforceFreeze(player, freeze.get());
            send(player, MSG_FREEZE_NOTICE);
            return;
        }
        releaseReturn(player, key);
    }

    /**
     * Runs one periodic expiration, release and enforcement pass on the game tick.
     *
     * @param now current time in epoch milliseconds
     */
    void tick(final long now) {
        if (!active || shuttingDown) {
            return;
        }
        try {
            expire(ModerationStore.Kind.FREEZE, now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not process expired freeze restrictions", ex);
        }
        try {
            expire(ModerationStore.Kind.JAIL, now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not process expired jail restrictions", ex);
        }
        try {
            releaseReturns();
        } catch (RuntimeException ex) {
            LOGGER.error("Could not release jailed players", ex);
        }
        try {
            enforceAll(now);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not enforce moderation restrictions", ex);
        }
    }

    /**
     * Adds a warning for a username, which may be offline.
     *
     * @param username warned account name
     * @param reason   reason of the warning
     * @param issuedBy name of the issuer
     * @param issuedAt issue time in epoch milliseconds
     * @return generated warning identifier
     */
    long warn(final String username, final String reason, final String issuedBy, final long issuedAt) {
        return store.addWarning(username, reason, issuedBy, issuedAt);
    }

    /**
     * Removes one warning by identifier.
     *
     * @param id warning identifier
     * @return removed warning, or empty when the identifier is unknown
     */
    Optional<ModerationStore.Warning> unwarn(final long id) {
        return store.removeWarning(id);
    }

    /**
     * Returns one page of warnings for a username.
     *
     * @param username warned account name
     * @param page     one-based page number
     * @param pageSize maximum number of warnings per page
     * @return page snapshot
     */
    ModerationStore.WarningPage warnings(final String username, final int page, final int pageSize) {
        return store.warnings(username, page, pageSize);
    }

    /**
     * Indexes a temporary ban so it appears in the ban list.
     * <p>
     * The index is derived state: the sanction itself is owned by the Avrix temporary moderation
     * utility, and a failure here must never be reported as a failed sanction.
     *
     * @param username  banned account name
     * @param expiresAt expiration of the ban
     */
    void indexTemporaryBan(final String username, final Instant expiresAt) {
        store.saveTemporaryBan(username, expiresAt.toEpochMilli());
    }

    /**
     * Drops a temporary ban from the ban list index after the ban was lifted.
     *
     * @param username account name whose temporary ban was lifted
     */
    void dropTemporaryBan(final String username) {
        store.removeTemporaryBan(username);
    }

    /**
     * Returns one page of indexed temporary bans whose deadline is still ahead.
     *
     * @param page     one-based page number
     * @param pageSize maximum number of bans per page
     * @param now      current time in epoch milliseconds
     * @return page snapshot
     */
    ModerationStore.TemporaryBanPage temporaryBans(final int page, final int pageSize, final long now) {
        return store.temporaryBans(page, pageSize, now);
    }

    /**
     * Checks whether an account has an unexpired jail sentence.
     *
     * @param username account name
     * @return {@code true} if the account is jailed
     */
    boolean isJailed(final String username) {
        return activeRestriction(ModerationStore.Kind.JAIL, Accounts.key(username),
                System.currentTimeMillis()).isPresent();
    }

    /**
     * Checks whether the current thread is teleporting the given player for a restriction.
     * <p>
     * The marker is bound only around the teleport utility call, so the travel store can ignore the
     * origin of a service move without suppressing ordinary positions of the same player.
     *
     * @param player player observed before a teleport, may be {@code null}
     * @return {@code true} if a moderation restriction is moving exactly this player
     */
    static boolean isMoving(final IsoPlayer player) {
        return player != null && MOVING.isBound() && MOVING.get() == player;
    }

    /**
     * Sends the text chat block notice to the author of a blocked message attempt.
     * <p>
     * The notice is best effort: a missing online player or an unattached command book skips it, and
     * delivery failures are logged without being rethrown, because the caller blocks the message
     * regardless of whether the notice arrives.
     *
     * @param username author of the blocked text chat attempt
     */
    void notifyGagged(final String username) {
        try {
            IsoPlayer player = Accounts.online(username).orElse(null);
            CommandBook current = book;
            if (player == null || current == null) {
                return;
            }
            ChatOutput.send(player, current.text(MSG_GAG_BLOCKED));
        } catch (RuntimeException | LinkageError ex) {
            LOGGER.warn("Could not notify '{}' about the blocked text message", username, ex);
        }
    }

    /**
     * Freezes an online player at the current position or refreshes an existing freeze deadline.
     *
     * @param target    player to freeze
     * @param expiresAt expiration time in epoch milliseconds, or {@link Long#MAX_VALUE} for permanent
     * @return {@code false} when the player is invalid or currently jailed
     */
    boolean freeze(final IsoPlayer target, final long expiresAt) {
        if (target == null) {
            return false;
        }
        String key = Accounts.key(target.getUsername());
        if (key == null || isJailed(key)) {
            return false;
        }
        long now = System.currentTimeMillis();
        ModerationStore.Location anchor = store.restriction(ModerationStore.Kind.FREEZE, key)
                .filter(existing -> existing.expiresAt() > now)
                .map(ModerationStore.Sanction::anchor)
                .orElseGet(() -> location(target));
        store.saveRestriction(ModerationStore.Kind.FREEZE, key, expiresAt, anchor, null);
        store.takeReturn(key);
        send(target, MSG_FREEZE_NOTICE);
        return true;
    }

    /**
     * Removes a freeze and notifies the player when they are online.
     *
     * @param username account name
     * @return {@code true} if a freeze was removed
     */
    boolean unfreeze(final String username) {
        Optional<ModerationStore.Sanction> removed = store.removeRestriction(ModerationStore.Kind.FREEZE, username);
        if (removed.isEmpty()) {
            return false;
        }
        IsoPlayer player = Accounts.online(username).orElse(null);
        if (player != null) {
            send(player, MSG_FREEZE_LIFTED);
        }
        return true;
    }

    /**
     * Jails an online player at the configured jail anchor and records the position to restore.
     * <p>
     * An active freeze of the same player is lifted because the jail enforcement owns the anchor.
     *
     * @param target    player to jail
     * @param expiresAt expiration time in epoch milliseconds, or {@link Long#MAX_VALUE} for permanent
     * @return {@code true} if an active freeze was lifted; {@code false} if no freeze existed, the
     *         player is invalid or no jail location is configured
     */
    boolean jail(final IsoPlayer target, final long expiresAt) {
        if (target == null) {
            return false;
        }
        Optional<ModerationStore.Location> configured = store.jailLocation();
        if (configured.isEmpty()) {
            return false;
        }
        String key = Accounts.key(target.getUsername());
        if (key == null) {
            return false;
        }
        boolean freezeLifted = store.restriction(ModerationStore.Kind.FREEZE, key).isPresent();
        Optional<ModerationStore.Sanction> existing = store.restriction(ModerationStore.Kind.JAIL, key);
        ModerationStore.Location release = existing.map(ModerationStore.Sanction::release).orElse(null);
        if (release == null) {
            release = store.pendingReturns().get(key);
        }
        if (release == null) {
            release = location(target);
        }
        store.saveRestriction(ModerationStore.Kind.JAIL, key, expiresAt, configured.get(), release);
        store.takeReturn(key);
        if (freezeLifted) {
            store.removeRestriction(ModerationStore.Kind.FREEZE, key);
        }
        if (outside(target, configured.get(), jailRadius())) {
            move(target, configured.get());
        }
        send(target, MSG_JAIL_NOTICE);
        return freezeLifted;
    }

    /**
     * Releases a player from jail and restores the recorded return position.
     * <p>
     * A player who is offline receives a pending return point that is applied on the next connection.
     *
     * @param username account name
     * @return {@code true} if a jail sentence was removed
     */
    boolean unjail(final String username) {
        String key = Accounts.key(username);
        if (key == null) {
            return false;
        }
        Optional<ModerationStore.Sanction> removed = store.removeRestriction(ModerationStore.Kind.JAIL, key);
        if (removed.isEmpty()) {
            return false;
        }
        Optional<ModerationStore.Location> pending = store.takeReturn(key);
        ModerationStore.Location release = removed.get().release();
        if (release == null) {
            release = pending.orElse(null);
        }
        IsoPlayer player = Accounts.online(key).orElse(null);
        if (release == null) {
            if (player != null) {
                send(player, MSG_JAIL_RELEASE);
            }
            return true;
        }
        if (player != null && !player.isDead()) {
            if (move(player, release)) {
                send(player, MSG_JAIL_RELEASE);
            } else {
                store.saveReturn(key, release);
            }
        } else {
            store.saveReturn(key, release);
        }
        return true;
    }

    /**
     * Stores the jail anchor and radius.
     *
     * @param anchor jail center
     * @param radius allowed horizontal distance from the center
     */
    void setJail(final ModerationStore.Location anchor, final double radius) {
        store.saveJail(anchor, radius);
    }

    /**
     * Returns the configured jail anchor.
     *
     * @return jail anchor, or empty when the command was never used
     */
    Optional<ModerationStore.Location> jailLocation() {
        return store.jailLocation();
    }

    /**
     * Resolves the anchor an actively jailed account must be placed at.
     * <p>
     * The rule matches the periodic enforcement: the currently configured jail location wins over the
     * anchor stored with the sentence. Only a sentence that is permanent or unexpired at {@code now}
     * counts. The lookup reads the cached restriction and the cached jail location only, so it
     * neither queries the database nor changes the stored sentence, its deadline or its release point.
     *
     * @param username account name to resolve
     * @param now      current time in epoch milliseconds
     * @return anchor of the active sentence, or empty when the account is not jailed
     */
    Optional<ModerationStore.Location> activeJailAnchor(final String username, final long now) {
        return activeRestriction(ModerationStore.Kind.JAIL, Accounts.key(username), now)
                .map(this::effectiveJailAnchor);
    }

    /**
     * Returns the radius that a new or updated jail location should use.
     *
     * @return stored radius when available, otherwise the configured default
     */
    double preferredJailRadius() {
        return store.jailRadius().orElse(configuredJailRadius);
    }

    private void expire(final ModerationStore.Kind kind, final long now) {
        for (ModerationStore.Sanction sanction : store.purgeExpired(kind, now)) {
            IsoPlayer player = Accounts.online(sanction.account()).orElse(null);
            if (player == null) {
                continue;
            }
            if (kind == ModerationStore.Kind.FREEZE) {
                send(player, MSG_FREEZE_EXPIRED);
                continue;
            }
            ModerationStore.Location release = sanction.release();
            if (release == null) {
                send(player, MSG_JAIL_EXPIRED);
            } else if (!player.isDead() && move(player, release)) {
                store.takeReturn(sanction.account());
                send(player, MSG_JAIL_EXPIRED);
            }
        }
    }

    private void releaseReturns() {
        for (Map.Entry<String, ModerationStore.Location> entry : store.pendingReturns().entrySet()) {
            if (store.restriction(ModerationStore.Kind.JAIL, entry.getKey()).isPresent()
                    || store.restriction(ModerationStore.Kind.FREEZE, entry.getKey()).isPresent()) {
                continue;
            }
            IsoPlayer player = Accounts.online(entry.getKey()).orElse(null);
            if (player == null || player.isDead()) {
                continue;
            }
            try {
                if (move(player, entry.getValue()) && store.takeReturn(entry.getKey()).isPresent()) {
                    send(player, MSG_JAIL_RELEASE);
                }
            } catch (RuntimeException ex) {
                LOGGER.warn("Could not release '{}' from jail", entry.getKey(), ex);
            }
        }
    }

    private void enforceAll(final long now) {
        for (ModerationStore.Sanction jail : store.restrictions(ModerationStore.Kind.JAIL)) {
            if (jail.expiresAt() <= now) {
                continue;
            }
            enforceJail(Accounts.online(jail.account()).orElse(null), jail);
        }
        for (ModerationStore.Sanction freeze : store.restrictions(ModerationStore.Kind.FREEZE)) {
            if (freeze.expiresAt() <= now
                    || store.restriction(ModerationStore.Kind.JAIL, freeze.account()).isPresent()) {
                continue;
            }
            enforceFreeze(Accounts.online(freeze.account()).orElse(null), freeze);
        }
    }

    private void enforceJail(final IsoPlayer player, final ModerationStore.Sanction sanction) {
        if (player == null || player.isDead()) {
            return;
        }
        enforce(player, effectiveJailAnchor(sanction), jailRadius());
    }

    /**
     * Selects the anchor used for a jail sentence.
     * <p>
     * A jail location configured later with {@code /setjail} replaces the anchor stored with the
     * sentence, so an existing prisoner follows the moved jail.
     *
     * @param sanction stored jail sentence
     * @return currently configured jail location, or the anchor stored with the sentence
     */
    private ModerationStore.Location effectiveJailAnchor(final ModerationStore.Sanction sanction) {
        return store.jailLocation().orElse(sanction.anchor());
    }

    private void enforceFreeze(final IsoPlayer player, final ModerationStore.Sanction sanction) {
        if (player == null || player.isDead()) {
            return;
        }
        enforce(player, sanction.anchor(), freezeRadius);
    }

    private void enforce(final IsoPlayer player, final ModerationStore.Location anchor, final double radius) {
        if (outside(player, anchor, radius)) {
            move(player, anchor);
        }
    }

    private void releaseReturn(final IsoPlayer player, final String key) {
        ModerationStore.Location location = store.pendingReturns().get(key);
        if (location != null && move(player, location) && store.takeReturn(key).isPresent()) {
            send(player, MSG_JAIL_RELEASE);
        }
    }

    private Optional<ModerationStore.Sanction> activeRestriction(final ModerationStore.Kind kind,
                                                                 final String key, final long now) {
        if (key == null) {
            return Optional.empty();
        }
        return store.restriction(kind, key).filter(sanction -> sanction.expiresAt() > now);
    }

    private double jailRadius() {
        return store.jailRadius().orElse(configuredJailRadius);
    }

    private boolean move(final IsoPlayer player, final ModerationStore.Location target) {
        try {
            // The scoped marker keeps the origin of a service move out of the backtrack store.
            boolean moved = ScopedValue.where(MOVING, player).call(() -> TeleportUtils.teleportPlayer(
                    player, (float) target.x(), (float) target.y(), (float) target.z()));
            if (moved) {
                return true;
            }
        } catch (Exception ex) {
            LOGGER.warn("Could not move '{}' to a moderation anchor", player.getUsername(), ex);
        }
        requestArea(target);
        return false;
    }

    private static void requestArea(final ModerationStore.Location location) {
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return;
        }
        try {
            ImportantAreaManager.getInstance().updateOrAdd((int) Math.floor(location.x()),
                    (int) Math.floor(location.y()));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not request the moderation area at {}, {}", location.x(), location.y(), ex);
        }
    }

    private static boolean outside(final IsoPlayer player, final ModerationStore.Location anchor, final double radius) {
        double dx = player.getX() - anchor.x();
        double dy = player.getY() - anchor.y();
        double dz = player.getZ() - anchor.z();
        return Math.abs(dz) > FLOOR_TOLERANCE || dx * dx + dy * dy > radius * radius;
    }

    private static ModerationStore.Location location(final IsoPlayer player) {
        return new ModerationStore.Location(player.getX(), player.getY(), player.getZ());
    }

    private void send(final IsoPlayer player, final String key) {
        CommandBook current = book;
        if (current != null) {
            ChatOutput.send(player, current.text(key));
        }
    }

    private double setting(final String key, final double fallback,
                           final double minimum, final double maximum) {
        CommentedConfigurationNode node = book.root().node("moderation", key);
        Object raw = node.raw();
        double value = fallback;
        if (raw instanceof Number number) {
            value = number.doubleValue();
        } else if (raw instanceof String text) {
            try {
                value = Double.parseDouble(text.strip());
            } catch (NumberFormatException ex) {
                LOGGER.warn("Invalid moderation.{} value '{}', using {}", key, raw, fallback);
                return fallback;
            }
        }
        if (!Double.isFinite(value) || value < minimum || value > maximum) {
            LOGGER.warn("Out of range moderation.{} value '{}', using {}", key, raw, fallback);
            return fallback;
        }
        return value;
    }
}
