package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.api.utils.WorldDistanceUtils;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Tracks citizens following online players and produces bounded movement decisions.
 * <p>
 * Configuration is read from the {@code follow} section. Subscriptions are keyed by citizen
 * identifier, bounded by {@code follow.maxFollowers}, and validated against the exact player and
 * connection identity captured at start. Expensive or repeated decisions are scheduled at least
 * {@code follow.intervalMillis} apart, and at most {@link #MAX_DUE_PER_TICK} due citizens are
 * returned per call in stable round-robin order. The class never scans all server players or
 * creates background tasks.
 */
final class Followers {

    private static final boolean DEFAULT_ENABLED = true;
    private static final int DEFAULT_MAX_DISTANCE = 35;
    private static final int MIN_MAX_DISTANCE = 4;
    private static final int MAX_MAX_DISTANCE = 80;
    private static final long DEFAULT_INTERVAL_MILLIS = 500L;
    private static final long MIN_INTERVAL_MILLIS = 250L;
    private static final long MAX_INTERVAL_MILLIS = 5000L;
    private static final int DEFAULT_MAX_FOLLOWERS = 16;
    private static final int MIN_MAX_FOLLOWERS = 1;
    private static final int MAX_MAX_FOLLOWERS = 128;
    private static final int DEFAULT_DISTANCE = 2;
    private static final int MIN_DISTANCE = 1;
    private static final int MAX_DISTANCE = 3;
    private static final int MAX_DUE_PER_TICK = 16;
    private static final int MAX_FAILURES = 30;
    private static final long MAX_FAILURE_BACKOFF_MILLIS = 8_000L;

    private final Settings settings;
    private final Map<UUID, Follower> followers = new LinkedHashMap<>();

    /**
     * Creates follower tracking from the configuration root.
     *
     * @param root configuration root containing the optional {@code follow} section, or null to
     *             use default settings
     */
    Followers(ConfigurationNode root) {
        this.settings = loadSettings(root);
    }

    /**
     * Parses and clamps follower settings from the configuration root.
     * <p>
     * A null root or a missing section yields default settings. Out-of-range numbers are clamped
     * to the nearest supported bound, while malformed or non-integral values fall back to their
     * defaults; in particular a malformed {@code follow.enabled} flag falls back to true.
     *
     * @param root configuration root containing the optional {@code follow} section, may be null
     * @return immutable parsed follower settings
     */
    static Settings loadSettings(ConfigurationNode root) {
        if (root == null) {
            return new Settings(DEFAULT_ENABLED, DEFAULT_MAX_DISTANCE, DEFAULT_INTERVAL_MILLIS,
                    DEFAULT_MAX_FOLLOWERS, DEFAULT_DISTANCE);
        }
        ConfigurationNode follow = root.node("follow");
        if (follow == null) {
            return new Settings(DEFAULT_ENABLED, DEFAULT_MAX_DISTANCE, DEFAULT_INTERVAL_MILLIS,
                    DEFAULT_MAX_FOLLOWERS, DEFAULT_DISTANCE);
        }
        boolean enabled = Routines.readBoolean(follow.node("enabled"), DEFAULT_ENABLED);
        int maxDistance = Routines.readClampedInt(follow.node("maxDistance"), DEFAULT_MAX_DISTANCE,
                MIN_MAX_DISTANCE, MAX_MAX_DISTANCE);
        long intervalMillis = Routines.readClampedLong(follow.node("intervalMillis"),
                DEFAULT_INTERVAL_MILLIS, MIN_INTERVAL_MILLIS, MAX_INTERVAL_MILLIS);
        int maxFollowers = Routines.readClampedInt(follow.node("maxFollowers"),
                DEFAULT_MAX_FOLLOWERS, MIN_MAX_FOLLOWERS, MAX_MAX_FOLLOWERS);
        int distance = Routines.readClampedInt(follow.node("distance"), DEFAULT_DISTANCE,
                MIN_DISTANCE, MAX_DISTANCE);
        return new Settings(enabled, maxDistance, intervalMillis, maxFollowers, distance);
    }

    /**
     * Checks whether following is enabled in the parsed configuration.
     *
     * @return true when {@code follow.enabled} is true
     */
    boolean enabled() {
        return settings.enabled();
    }

    /**
     * Subscribes a citizen to follow an online player.
     * <p>
     * The subscription is refused when followers are disabled, arguments are null, the citizen is
     * already subscribed, the follower limit is reached, the player is not an active fully
     * connected online player, the player is dead, or the citizen and player are not on the same
     * floor within {@code follow.maxDistance}.
     *
     * @param npc citizen that should follow the player
     * @param player online player being followed
     * @param now current time in milliseconds used for the first scheduling deadline
     * @return true when the subscription was added, false otherwise
     */
    synchronized boolean start(Citizen npc, IsoPlayer player, long now) {
        if (!settings.enabled() || npc == null || player == null) {
            return false;
        }
        UUID id = npc.id();
        if (followers.containsKey(id) || followers.size() >= settings.maxFollowers()) {
            return false;
        }
        UdpConnection connection = activeConnection(player);
        if (connection == null || !withinStartRange(npc, player)) {
            return false;
        }
        followers.put(id, new Follower(new WeakReference<>(player), player.getOnlineID(),
                connection.getConnectedGUID(), now));
        return true;
    }

    /**
     * Checks whether a citizen is currently subscribed as a follower.
     *
     * @param id citizen identifier, may be null
     * @return true when the identifier has a follower subscription
     */
    synchronized boolean contains(UUID id) {
        return id != null && followers.containsKey(id);
    }

    /**
     * Resolves the player followed by a subscribed citizen after validating the online identity.
     * <p>
     * The exact player instance captured at start must still be online on the same active
     * connection and still expose the same online identifier. A missing weak reference, a
     * disconnected player or a reused online identifier yields null.
     *
     * @param id citizen identifier, may be null
     * @return validated online player, or null when the citizen is not followed or the player is
     *         no longer the same active online player
     */
    synchronized IsoPlayer player(UUID id) {
        if (id == null) {
            return null;
        }
        Follower follower = followers.get(id);
        return follower == null ? null : resolve(follower);
    }

    /**
     * Checks whether at least one subscribed citizen currently follows the exact given player.
     * <p>
     * The check is bounded by {@code follow.maxFollowers} and only counts a subscription whose
     * captured player still resolves to the exact active connected player instance.
     *
     * @param leader candidate followed player, may be null
     * @return true when at least one subscription resolves to the exact player instance
     */
    synchronized boolean leads(IsoPlayer leader) {
        if (leader == null || followers.isEmpty()) {
            return false;
        }
        for (Follower follower : followers.values()) {
            if (follower.player.get() == leader && resolve(follower) == leader) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes a follower subscription.
     *
     * @param id citizen identifier, may be null
     * @return true when a subscription existed and was removed
     */
    synchronized boolean remove(UUID id) {
        return id != null && followers.remove(id) != null;
    }

    /**
     * Removes every follower subscription.
     */
    synchronized void clear() {
        followers.clear();
    }

    /**
     * Checks whether no follower subscriptions exist.
     *
     * @return true when no citizen is subscribed
     */
    synchronized boolean empty() {
        return followers.isEmpty();
    }

    /**
     * Returns a bounded list of subscribed citizens whose decision interval has elapsed.
     * <p>
     * Selected citizens are rescheduled by {@code follow.intervalMillis} and moved to the end of
     * the iteration order, so repeated calls with more due citizens than the per-call budget
     * rotate fairly. When no citizen is due, an empty immutable list is returned.
     *
     * @param now current time in milliseconds
     * @return immutable list of due citizen identifiers, possibly empty
     */
    synchronized List<UUID> due(long now) {
        if (followers.isEmpty()) {
            return List.of();
        }
        int limit = Math.min(settings.maxFollowers(), MAX_DUE_PER_TICK);
        List<UUID> due = new ArrayList<>();
        for (Map.Entry<UUID, Follower> entry : followers.entrySet()) {
            if (due.size() >= limit) {
                break;
            }
            if (now >= entry.getValue().nextDueMillis) {
                due.add(entry.getKey());
            }
        }
        if (due.isEmpty()) {
            return List.of();
        }
        for (UUID id : due) {
            Follower follower = followers.remove(id);
            if (follower == null) {
                continue;
            }
            follower.nextDueMillis = nextDue(now);
            followers.put(id, follower);
        }
        return List.copyOf(due);
    }

    /**
     * Decides what the service should do for a follower on its scheduled tick.
     * <p>
     * An absent subscription, invalid or reused player identity, dead target, different floor or
     * target beyond {@code follow.maxDistance} yields END. A target within {@code follow.distance}
     * yields HOLD. When the target tile is unchanged and navigation is active, or when another
     * move is attempted before the configured interval, KEEP is returned. Otherwise MOVE is
     * returned with the target player's tile.
     *
     * @param npc current citizen state
     * @param now current time in milliseconds
     * @param navigating whether the service currently has an active navigation for this citizen
     * @return decision describing the next action, never null
     */
    synchronized Decision decide(Citizen npc, long now, boolean navigating) {
        if (npc == null) {
            return new Decision(Kind.END, 0, 0);
        }
        Follower follower = followers.get(npc.id());
        if (follower == null) {
            return new Decision(Kind.END, 0, 0);
        }
        follower.nextDueMillis = nextDue(now);
        IsoPlayer player = resolve(follower);
        if (player == null) {
            return new Decision(Kind.END, 0, 0);
        }
        boolean alive = !player.isDead() && player.isAlive();
        Decision decision = evaluate(npc.x(), npc.y(), npc.z(),
                player.getX(), player.getY(), player.getZ(), alive,
                navigating, follower.hasTarget, follower.targetX, follower.targetY,
                follower.planned, follower.lastPlanMillis, now,
                follower.failures > 0, follower.failedX, follower.failedY,
                follower.backoffUntilMillis, settings);
        switch (decision.kind()) {
            case END -> {
                follower.hasTarget = false;
                follower.clearFailures();
            }
            case HOLD -> {
                follower.hasTarget = false;
                follower.clearFailures();
            }
            case MOVE -> {
                if (follower.failures > 0 && (follower.failedX != decision.x()
                        || follower.failedY != decision.y())) {
                    follower.clearFailures();
                }
                follower.hasTarget = true;
                follower.planned = true;
                follower.targetX = decision.x();
                follower.targetY = decision.y();
                follower.lastPlanMillis = now;
            }
            case KEEP -> {
                if (follower.failures > 0 && (follower.failedX != decision.x()
                        || follower.failedY != decision.y())) {
                    follower.clearFailures();
                }
            }
            default -> throw new IllegalStateException(
                    "Unknown follower decision kind: " + decision.kind());
        }
        return decision;
    }

    /**
     * Records a navigation or initial planning failure for a follower.
     * <p>
     * Failures are counted per identical planned destination and produce an exponential backoff
     * starting at the configured decision interval and capped at eight seconds. A failure for a
     * different destination starts a new streak with the base backoff. While the backoff for the
     * identical destination is active, further decision calls keep the follower idle instead of
     * requesting a new move. HOLD decisions and new subscriptions clear the failure state, and a
     * target tile change clears it so the new destination is handled with the normal interval.
     * Unknown identifiers and followers without a current target are ignored.
     *
     * @param id citizen identifier, may be null
     * @param now current time in milliseconds when the failure was observed
     */
    synchronized void failed(UUID id, long now) {
        if (id == null) {
            return;
        }
        Follower follower = followers.get(id);
        if (follower == null || !follower.hasTarget) {
            return;
        }
        int destinationX = follower.targetX;
        int destinationY = follower.targetY;
        boolean sameDestination = follower.failures > 0
                && follower.failedX == destinationX && follower.failedY == destinationY;
        int failures = nextFailureCount(follower.failures, follower.failedX, follower.failedY,
                destinationX, destinationY);
        follower.failures = failures;
        follower.failedX = destinationX;
        follower.failedY = destinationY;
        long deadline = advance(now, failureBackoffMillis(failures, settings.intervalMillis()));
        if (sameDestination) {
            follower.backoffUntilMillis = Math.max(follower.backoffUntilMillis, deadline);
        } else {
            follower.backoffUntilMillis = deadline;
        }
    }

    /**
     * Evaluates a follower decision from primitive state without accessing game objects.
     * <p>
     * This routine contains the range, floor, hold-distance and replanning rules used by
     * {@link #decide(Citizen, long, boolean)} and is kept package-private for headless tests.
     *
     * @param npcX citizen world x coordinate
     * @param npcY citizen world y coordinate
     * @param npcZ citizen floor
     * @param targetX target player world x coordinate
     * @param targetY target player world y coordinate
     * @param targetZ target player world z coordinate
     * @param targetAlive whether the target player is alive
     * @param navigating whether navigation is currently active
     * @param hasTarget whether a previous move target is stored
     * @param planX stored target tile x coordinate
     * @param planY stored target tile y coordinate
     * @param planned whether a previous move was ever planned
     * @param lastPlanMillis time of the previous move plan
     * @param now current time in milliseconds
     * @param settings parsed follower settings
     * @return decision determined by the supplied state
     * @throws NullPointerException if settings is null
     */
    static Decision evaluate(float npcX, float npcY, int npcZ,
                             float targetX, float targetY, float targetZ, boolean targetAlive,
                             boolean navigating, boolean hasTarget, int planX, int planY,
                             boolean planned, long lastPlanMillis, long now, Settings settings) {
        return evaluate(npcX, npcY, npcZ, targetX, targetY, targetZ, targetAlive,
                navigating, hasTarget, planX, planY, planned, lastPlanMillis, now,
                false, 0, 0, 0L, settings);
    }

    /**
     * Evaluates a follower decision including the active failure backoff state.
     * <p>
     * The active failure backoff only suppresses moves toward the identical failed destination.
     * A different target tile is not blocked by the old backoff and still follows the normal
     * planning interval.
     *
     * @param npcX citizen world x coordinate
     * @param npcY citizen world y coordinate
     * @param npcZ citizen floor
     * @param targetX target player world x coordinate
     * @param targetY target player world y coordinate
     * @param targetZ target player world z coordinate
     * @param targetAlive whether the target player is alive
     * @param navigating whether navigation is currently active
     * @param hasTarget whether a previous move target is stored
     * @param planX stored target tile x coordinate
     * @param planY stored target tile y coordinate
     * @param planned whether a previous move was ever planned
     * @param lastPlanMillis time of the previous move plan
     * @param now current time in milliseconds
     * @param failureActive whether a failure backoff state is present
     * @param failedX failed destination tile x coordinate
     * @param failedY failed destination tile y coordinate
     * @param backoffUntilMillis time when the active backoff expires
     * @param settings parsed follower settings
     * @return decision determined by the supplied state
     * @throws NullPointerException if settings is null
     */
    static Decision evaluate(float npcX, float npcY, int npcZ,
                             float targetX, float targetY, float targetZ, boolean targetAlive,
                             boolean navigating, boolean hasTarget, int planX, int planY,
                             boolean planned, long lastPlanMillis, long now,
                             boolean failureActive, int failedX, int failedY,
                             long backoffUntilMillis, Settings settings) {
        Objects.requireNonNull(settings, "settings");
        if (!targetAlive || !Float.isFinite(npcX) || !Float.isFinite(npcY)
                || !Float.isFinite(targetX) || !Float.isFinite(targetY)
                || !Float.isFinite(targetZ)) {
            return new Decision(Kind.END, 0, 0);
        }
        int targetFloor = tile(targetZ);
        if (targetFloor != npcZ) {
            return new Decision(Kind.END, 0, 0);
        }
        if (!WorldDistanceUtils.isWithinRadius(npcX, npcY, targetX, targetY,
                settings.maxDistance())) {
            return new Decision(Kind.END, 0, 0);
        }
        int tileX = tile(targetX);
        int tileY = tile(targetY);
        if (WorldDistanceUtils.isWithinRadius(npcX, npcY, targetX, targetY,
                settings.distance())) {
            return new Decision(Kind.HOLD, tileX, tileY);
        }
        boolean sameFailedDestination = failureActive
                && failedX == tileX && failedY == tileY;
        if (sameFailedDestination && now < backoffUntilMillis) {
            return new Decision(Kind.KEEP, tileX, tileY);
        }
        if (navigating && hasTarget && planX == tileX && planY == tileY) {
            return new Decision(Kind.KEEP, tileX, tileY);
        }
        boolean replanAllowed = !planned
                || now - lastPlanMillis >= settings.intervalMillis();
        if (!replanAllowed) {
            return new Decision(Kind.KEEP, tileX, tileY);
        }
        return new Decision(Kind.MOVE, tileX, tileY);
    }

    /**
     * Computes the exponential backoff for a failure streak.
     * <p>
     * The first failure waits for the configured decision interval, and every further failure
     * doubles the wait up to eight seconds. Non-positive failure counts are treated as the first
     * failure, and non-positive intervals produce no wait.
     *
     * @param failures consecutive failure count for the same destination
     * @param intervalMillis configured base decision interval in milliseconds
     * @return backoff duration in milliseconds, never above eight seconds
     */
    static long failureBackoffMillis(int failures, long intervalMillis) {
        long backoff = Math.min(MAX_FAILURE_BACKOFF_MILLIS, Math.max(0L, intervalMillis));
        if (failures <= 1 || backoff == 0L) {
            return backoff;
        }
        for (int step = 1; step < failures && backoff < MAX_FAILURE_BACKOFF_MILLIS; step++) {
            if (backoff > MAX_FAILURE_BACKOFF_MILLIS / 2) {
                backoff = MAX_FAILURE_BACKOFF_MILLIS;
            } else {
                backoff *= 2L;
            }
        }
        return backoff;
    }

    /**
     * Computes the failure streak for a destination.
     * <p>
     * The streak increments only when the new destination is identical to the previous failed
     * destination. Any other destination, including the first failure, starts a new streak at
     * one. The streak is capped to avoid unbounded growth.
     *
     * @param previousFailures previous consecutive failure count
     * @param failedX previous failed destination tile x coordinate
     * @param failedY previous failed destination tile y coordinate
     * @param destinationX new failed destination tile x coordinate
     * @param destinationY new failed destination tile y coordinate
     * @return updated failure streak
     */
    static int nextFailureCount(int previousFailures, int failedX, int failedY,
                                int destinationX, int destinationY) {
        boolean sameDestination = previousFailures > 0
                && failedX == destinationX && failedY == destinationY;
        if (!sameDestination) {
            return 1;
        }
        return previousFailures >= MAX_FAILURES ? MAX_FAILURES : previousFailures + 1;
    }

    private boolean withinStartRange(Citizen npc, IsoPlayer player) {
        if (player.isDead() || !player.isAlive()) {
            return false;
        }
        float x = player.getX();
        float y = player.getY();
        float z = player.getZ();
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            return false;
        }
        if (tile(z) != npc.z()) {
            return false;
        }
        return WorldDistanceUtils.isWithinRadius(npc.x(), npc.y(), x, y,
                settings.maxDistance());
    }

    /**
     * Resolves the active fully connected server connection owning the exact player identity.
     *
     * @param player player to resolve, may be null
     * @return active fully connected connection, or null when the exact online player is absent
     */
    static UdpConnection activeConnection(IsoPlayer player) {
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        if (connection == null || !connection.isFullyConnected()
                || !connection.hasPlayer(player)) {
            return null;
        }
        short onlineId = player.getOnlineID();
        if (onlineId < 0) {
            return null;
        }
        IsoPlayer indexed = PlayerLookupUtils.getPlayerByOnlineId(onlineId).orElse(null);
        if (indexed != player) {
            return null;
        }
        return connection;
    }

    private static IsoPlayer resolve(Follower follower) {
        IsoPlayer player = follower.player.get();
        if (player == null) {
            return null;
        }
        if (player.getOnlineID() != follower.onlineId) {
            return null;
        }
        UdpConnection connection = activeConnection(player);
        if (connection == null || connection.getConnectedGUID() != follower.connectionGuid) {
            return null;
        }
        return player;
    }

    private long nextDue(long now) {
        return advance(now, settings.intervalMillis());
    }

    private static long advance(long now, long duration) {
        if (duration <= 0L) {
            return now;
        }
        if (now > Long.MAX_VALUE - duration) {
            return Long.MAX_VALUE;
        }
        return now + duration;
    }

    private static int tile(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    /**
     * Action kind produced for one follower decision.
     */
    enum Kind {
        /**
         * Stops following and cancels navigation.
         */
        END,
        /**
         * Cancels navigation while staying within the follow distance.
         */
        HOLD,
        /**
         * Plans a new approach toward the target player's tile.
         */
        MOVE,
        /**
         * Keeps the current navigation target without replanning.
         */
        KEEP
    }

    /**
     * Decision returned by {@link #decide(Citizen, long, boolean)}.
     *
     * @param kind action kind to execute
     * @param x target tile x coordinate, or zero when no valid target was available
     * @param y target tile y coordinate, or zero when no valid target was available
     */
    record Decision(Kind kind, int x, int y) {
    }

    /**
     * Immutable parsed follower settings.
     *
     * @param enabled whether following is enabled
     * @param maxDistance maximum same-floor distance from the target in tiles, 4 to 80
     * @param intervalMillis minimum interval between decisions in milliseconds, 250 to 5000
     * @param maxFollowers maximum simultaneous follower subscriptions, 1 to 128
     * @param distance distance at which a follower holds position in tiles, 1 to 3
     */
    record Settings(boolean enabled, int maxDistance, long intervalMillis,
                    int maxFollowers, int distance) {
    }

    private static final class Follower {
        private final WeakReference<IsoPlayer> player;
        private final short onlineId;
        private final long connectionGuid;
        private long nextDueMillis;
        private boolean hasTarget;
        private int targetX;
        private int targetY;
        private boolean planned;
        private long lastPlanMillis;
        private int failures;
        private int failedX;
        private int failedY;
        private long backoffUntilMillis;

        private Follower(WeakReference<IsoPlayer> player, short onlineId, long connectionGuid,
                         long nextDueMillis) {
            this.player = player;
            this.onlineId = onlineId;
            this.connectionGuid = connectionGuid;
            this.nextDueMillis = nextDueMillis;
        }

        private void clearFailures() {
            failures = 0;
            failedX = 0;
            failedY = 0;
            backoffUntilMillis = 0L;
        }
    }
}
