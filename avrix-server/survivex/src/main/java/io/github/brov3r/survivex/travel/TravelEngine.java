package io.github.brov3r.survivex.travel;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.api.utils.SafehouseUtils;
import com.avrix.api.utils.TeleportUtils;
import com.avrix.api.utils.ZombiePopulationUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.moderation.Restrictions;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.ImportantAreaManager;
import zombie.core.math.PZMath;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.iso.areas.SafeHouse;

import java.time.Duration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * Registers and executes the player travel commands of the plugin.
 * <p>
 * Exact travel accepts a destination that may still be unloaded: the destination area is
 * marked important and the move is retried on later game ticks. Random and unstuck travel only
 * use loaded, safe squares that the player is allowed to enter.
 */
final class TravelEngine {

    private static final Logger LOGGER = LoggerFactory.getLogger(TravelEngine.class);
    private static final int SEARCH_RADIUS = 2;
    private static final int UNSTUCK_RADIUS = 3;
    private static final int EXACT_RETRIES = 32;
    private static final int SAMPLE_RETRIES = 12;
    private static final Duration RETRY_DELAY = Duration.ofMillis(250);
    private static final String TPR_USAGE = "/tpr";
    private static final String UNSTUCK_USAGE = "/unstuck";
    private static final String TARGET_SEPARATOR = " — ";

    private final CommandBook book;
    private final Places places;
    private final TpaWarmup warmup;
    private final Set<IsoPlayer> pending = Collections.synchronizedSet(
            Collections.newSetFromMap(new IdentityHashMap<>()));
    private List<TownZones.TownZone> townZoneCache;

    /**
     * Creates the travel engine and registers its commands and messages.
     *
     * @param book   command registry shared by the plugin
     * @param places travel store used to remember teleport origins
     * @throws NullPointerException if the registry or the travel store is {@code null}
     */
    TravelEngine(CommandBook book, Places places) {
        this.book = Objects.requireNonNull(book, "book");
        this.places = Objects.requireNonNull(places, "places");
        this.warmup = TpaWarmup.load(book.root());
        defaults();
        initializeSettings();
        book.add("tpr", "tprandom,rtp,wild", TPR_USAGE, "survivex.tpr", 300, this::randomCommand);
        book.add("unstuck", "stuck", UNSTUCK_USAGE, "survivex.unstuck", 600, this::unstuckCommand);
        new OfflineTravel(book, this);
    }

    /**
     * Travels to an exact destination, including one whose squares are not loaded yet.
     * <p>
     * A {@code null} point means that no destination is stored. An occupied but otherwise safe
     * destination is accepted for exact travel.
     *
     * @param player player to move
     * @param point  destination coordinates
     * @param target localized destination description, or {@code null} to omit it
     * @return localized reply for the command caller
     */
    String move(IsoPlayer player, Point point, String target) {
        return moveResult(player, point, target, null).message();
    }

    /**
     * Moves a player to a destination, sends the result and shows the destination description.
     *
     * @param player player to move
     * @param point  destination coordinates
     * @param target localized destination description, or {@code null} to omit it
     * @return resolved result with its start and waiting state
     */
    MoveResult moveAndNotify(IsoPlayer player, Point point, String target) {
        MoveResult result = moveResult(player, point, target, null);
        ChatOutput.send(player, result.message());
        return result;
    }

    /**
     * Teleports a player to a valid landing inside their own safehouse.
     * <p>
     * A loaded, free and reachable tile inside the safehouse rectangle is preferred. When no such
     * tile is loaded yet, the safehouse center is requested and the search is repeated on later
     * ticks; membership and access are rechecked on every attempt.
     *
     * @param player    player to move
     * @param safehouse safehouse the player owns or belongs to
     * @param target    localized destination description, or {@code null} to omit it
     * @return localized reply for the command caller
     */
    String moveToSafehouse(IsoPlayer player, SafeHouse safehouse, String target) {
        if (player == null || safehouse == null) {
            return book.text("travel-shome-none");
        }
        if (Restrictions.isJailed(player.getUsername())) {
            return book.text(Restrictions.MSG_JAIL_NOTICE);
        }
        if (!SafehouseUtils.isAllowed(safehouse, player)) {
            return book.text("landing-safehouse");
        }

        IsoGridSquare landing = safehouseLanding(player, safehouse);
        if (landing != null) {
            return move(player, new Point(landing.getX() + 0.5f, landing.getY() + 0.5f, landing.getZ()),
                    target);
        }
        if (!canTeleportFrom(player)) {
            return book.text("landing-failed");
        }
        if (!begin(player)) {
            return book.text("landing-busy");
        }
        int centerX = safehouse.getX() + safehouse.getW() / 2;
        int centerY = safehouse.getY() + safehouse.getH() / 2;
        boolean scheduled = false;
        try {
            // Loading the center chunk makes the rectangle available for the landing search.
            if (!requestArea(centerX, centerY)) {
                return book.text("landing-failed");
            }
            scheduleSafehouse(player, safehouse, EXACT_RETRIES, target);
            scheduled = true;
            return withTarget(target, true, book.text("landing-wait"));
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not start a safehouse teleport for {}", player.getUsername(), exception);
            return book.text("landing-failed");
        } finally {
            if (!scheduled) {
                end(player);
            }
        }
    }

    /**
     * Resolves a destination and starts the move, adding the destination description on success.
     *
     * @param player player to move
     * @param point  destination coordinates
     * @param target localized destination description, or {@code null} to omit it
     * @param guard  guard applied before every delayed attempt, or {@code null} when not a request
     * @return localized reply together with the start state
     */
    private MoveResult moveResult(IsoPlayer player, Point point, String target, TpaGuard guard) {
        if (player == null || player.isDead()) {
            return failed("landing-failed");
        }
        if (Restrictions.isJailed(player.getUsername())) {
            return failed(Restrictions.MSG_JAIL_NOTICE);
        }
        if (point == null) {
            return failed("landing-unset");
        }
        if (!Float.isFinite(point.x()) || !Float.isFinite(point.y()) || !Float.isFinite(point.z())) {
            return failed("landing-out-of-bounds");
        }

        int x = PZMath.fastfloor(point.x());
        int y = PZMath.fastfloor(point.y());
        int z = PZMath.fastfloor(point.z());
        IsoMetaGrid grid = metaGrid();
        if (grid == null || !grid.isValidSquare(x, y) || z < -32 || z > 31) {
            return failed("landing-out-of-bounds");
        }
        SafeHouse safehouse = SafehouseUtils.getAt(x + 0.5f, y + 0.5f);
        if (safehouse != null && !SafehouseUtils.isAllowed(safehouse, player)) {
            return failed("landing-safehouse");
        }
        if (!canTeleportFrom(player)) {
            return failed("landing-failed");
        }
        if (!begin(player)) {
            return failed("landing-busy");
        }

        boolean scheduled = false;
        try {
            IsoGridSquare square = square(x, y, z);
            if (square != null && loaded(square)) {
                MoveResult result = travel(player, square, false);
                return new MoveResult(withTarget(target, result.started(), result.message()),
                        result.started(), result.waiting());
            }

            // Keep the destination region important while its chunks are loading.
            if (!requestArea(x, y)) {
                return failed("landing-failed");
            }
            scheduleTravel(player, x, y, z, EXACT_RETRIES, guard, target);
            scheduled = true;
            return new MoveResult(withTarget(target, true, book.text("landing-wait")), true, true);
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not start a teleport for {}", player.getUsername(), exception);
            return failed("landing-failed");
        } finally {
            if (!scheduled) {
                end(player);
            }
        }
    }

    /**
     * Finds the nearest loaded, free and reachable square inside a safehouse.
     *
     * @param player    player that will be moved
     * @param safehouse safehouse that defines the search area
     * @return best landing square, or {@code null} when no candidate is loaded and safe
     */
    private IsoGridSquare safehouseLanding(IsoPlayer player, SafeHouse safehouse) {
        IsoCell cell = cell();
        if (cell == null) {
            return null;
        }
        int centerX = safehouse.getX() + safehouse.getW() / 2;
        int centerY = safehouse.getY() + safehouse.getH() / 2;
        int playerZ = PZMath.fastfloor(player.getZ());
        int[] floors = playerZ == 0 ? new int[]{0} : new int[]{playerZ, 0};
        for (int z : floors) {
            IsoGridSquare best = null;
            long bestDistance = Long.MAX_VALUE;
            for (int x = safehouse.getX(); x < safehouse.getX2(); x++) {
                for (int y = safehouse.getY(); y < safehouse.getY2(); y++) {
                    IsoGridSquare square = cell.getGridSquare(x, y, z);
                    if (!safe(player, square, true, null, 0.0f)) {
                        continue;
                    }
                    long dx = (long) x - centerX;
                    long dy = (long) y - centerY;
                    long distance = dx * dx + dy * dy;
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = square;
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    /**
     * Schedules the next bounded attempt to find a safe landing inside a safehouse.
     *
     * @param player    player to move
     * @param safehouse safehouse that defines the search area
     * @param remaining attempts left, including the attempt to schedule
     * @param target    localized destination description kept until the arrival
     */
    private void scheduleSafehouse(IsoPlayer player, SafeHouse safehouse, int remaining, String target) {
        if (remaining <= 0) {
            end(player);
            if (PlayerLookupUtils.isOnline(player) && !player.isDead()) {
                send(player, "landing-unsafe");
            }
            return;
        }
        Scheduler.get().runLaterOnTick(book.owner(), RETRY_DELAY,
                () -> attemptSafehouse(player, safehouse, remaining, target));
    }

    /**
     * Rechecks membership and repeats the safehouse landing search once the center is loaded.
     *
     * @param player    player to move
     * @param safehouse safehouse that defines the search area
     * @param remaining attempts left, including this attempt
     * @param target    localized destination description kept until the arrival
     */
    private void attemptSafehouse(IsoPlayer player, SafeHouse safehouse, int remaining, String target) {
        boolean finished = false;
        try {
            if (!PlayerLookupUtils.isOnline(player) || player.isDead()) {
                finished = true;
                return;
            }
            if (!SafehouseUtils.isAllowed(safehouse, player)) {
                finished = true;
                send(player, "landing-safehouse");
                return;
            }
            if (!canTeleportFrom(player)) {
                finished = true;
                send(player, "landing-failed");
                return;
            }

            int centerX = safehouse.getX() + safehouse.getW() / 2;
            int centerY = safehouse.getY() + safehouse.getH() / 2;
            IsoGridSquare center = square(centerX, centerY, 0);
            if (!loaded(center)) {
                scheduleSafehouse(player, safehouse, remaining - 1, target);
                return;
            }

            IsoGridSquare landing = safehouseLanding(player, safehouse);
            if (landing == null) {
                scheduleSafehouse(player, safehouse, remaining - 1, target);
                return;
            }
            MoveResult result = travel(player, landing, true);
            ChatOutput.send(player, withTarget(target, result.started(), result.message()));
            finished = true;
        } catch (RuntimeException exception) {
            finished = true;
            LOGGER.warn("A safehouse teleport retry failed for {}", player.getUsername(), exception);
            if (PlayerLookupUtils.isOnline(player)) {
                send(player, "landing-failed");
            }
        } finally {
            if (finished) {
                end(player);
            }
        }
    }

    private MoveResult failed(String key) {
        return new MoveResult(book.text(key), false, false);
    }

    /**
     * Prefixes a move reply with the localized destination description.
     * <p>
     * The description is already produced by {@link CommandBook#text(String, Object...)}, so this
     * method only joins finished text and never escapes it again. A refused move keeps its error alone.
     *
     * @param target  localized destination description, or {@code null} when the command has none
     * @param started whether the move was started; refused moves never receive the description
     * @param message localized result or wait message
     * @return combined reply for a started move, otherwise the unchanged message
     */
    static String withTarget(String target, boolean started, String message) {
        if (!started || target == null || target.isBlank()) {
            return message;
        }
        return target + TARGET_SEPARATOR + message;
    }

    /**
     * Result of a resolved move request.
     *
     * @param message localized reply intended for the moved player
     * @param started whether the move was completed or scheduled
     * @param waiting whether the move is waiting for its destination chunks
     */
    record MoveResult(String message, boolean started, boolean waiting) {
    }

    /**
     * Starts an accepted teleport request for the requester.
     * <p>
     * A zero configured delay performs the move immediately. A positive delay reserves the
     * requester, checks movement and session validity on every game tick, and moves to the
     * recipient's position at the deadline.
     *
     * @param requester       player being teleported
     * @param recipient       player whose position is the destination
     * @param permissionCheck re-evaluates the configured tpa permission before the final move
     * @return caller-facing failure, or {@code null} when the request was accepted
     */
    String startTpa(IsoPlayer requester, IsoPlayer recipient, Predicate<IsoPlayer> permissionCheck) {
        if (requester == null || recipient == null || permissionCheck == null) {
            return book.text("landing-failed");
        }
        if (Restrictions.isJailed(requester.getUsername())) {
            return book.text(Restrictions.MSG_JAIL_NOTICE);
        }
        if (!sameSession(requester)) {
            return book.text("travel-tpa-offline", requester.getUsername());
        }

        String requesterName = username(requester);
        String recipientName = username(recipient);
        if (requesterName == null || recipientName == null) {
            return book.text("landing-failed");
        }

        TpaGuard recheck = new TpaGuard(requester, requesterName, recipient, recipientName,
                permissionCheck);
        String target = book.text("landing-target-player", recipientName);
        if (warmup.seconds() <= 0) {
            MoveResult result = moveResult(requester, Point.of(recipient), target, recheck);
            ChatOutput.send(requester, result.message());
            return result.started() ? null : result.message();
        }

        Point start = Point.of(requester);
        if (!begin(requester)) {
            return book.text("landing-busy");
        }

        Warmup state = new Warmup(requester, requesterName, recipient, recipientName,
                start, System.nanoTime(), permissionCheck);
        boolean owned = true;
        try {
            ChatOutput.send(requester, withTarget(target, true, book.text(
                    warmup.cancelOnMove() ? "travel-tpa-wait-still" : "travel-tpa-wait",
                    warmup.seconds())));
            if (!scheduleTpa(state)) {
                notifyInterrupted(state);
                return book.text("failed");
            }
            owned = false;
            return null;
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not start a teleport warmup for {}", requesterName, exception);
            if (owned) {
                notifyInterrupted(state);
            }
            return book.text("failed");
        } finally {
            if (owned) {
                end(requester);
            }
        }
    }

    private void tickTpa(Warmup state) {
        boolean owned = true;
        try {
            IsoPlayer requester = Accounts.online(state.requesterName()).orElse(null);
            IsoPlayer recipient = Accounts.online(state.recipientName()).orElse(null);
            if (!alive(requester, state.requester()) || !alive(recipient, state.recipient())) {
                notifyInterrupted(state);
                return;
            }

            if (warmup.moved(state.start(), Point.of(requester))) {
                notifyInterrupted(state, "travel-tpa-moved");
                return;
            }

            if (!warmup.ready(System.nanoTime() - state.startedNanos())) {
                if (!scheduleTpa(state)) {
                    notifyInterrupted(state);
                    return;
                }
                owned = false;
                return;
            }

            TpaGuard recheck = guard(state);
            if (!recheck.valid()) {
                notifyInterrupted(state);
                return;
            }

            // moveResult(...) acquires its own reservation, so the warmup must release first.
            end(requester);
            owned = false;
            MoveResult result = moveResult(requester, Point.of(recipient),
                    book.text("landing-target-player", state.recipientName()), recheck);
            ChatOutput.send(requester, result.message());
        } catch (RuntimeException exception) {
            LOGGER.warn("Teleport warmup failed for {}", state.requesterName(), exception);
            if (owned) {
                notifyInterrupted(state);
            }
        } finally {
            if (owned) {
                end(state.requester());
            }
        }
    }

    private void notifyInterrupted(Warmup state) {
        notifyInterrupted(guard(state), "travel-tpa-interrupted");
    }

    private void notifyInterrupted(Warmup state, String requesterKey) {
        notifyInterrupted(guard(state), requesterKey);
    }

    private void notifyInterrupted(TpaGuard guard, String requesterKey) {
        IsoPlayer requester = Accounts.online(guard.requesterName()).orElse(null);
        if (requester == guard.requester()) {
            sendQuietly(requester, requesterKey);
        }
        IsoPlayer recipient = Accounts.online(guard.recipientName()).orElse(null);
        if (recipient == guard.recipient()) {
            sendQuietly(recipient, "travel-tpa-interrupted");
        }
    }

    private TpaGuard guard(Warmup state) {
        return new TpaGuard(state.requester(), state.requesterName(), state.recipient(),
                state.recipientName(), state.permissionCheck());
    }

    private void sendQuietly(IsoPlayer player, String key) {
        try {
            send(player, key);
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not send a teleport warmup message to {}", player.getUsername(), exception);
        }
    }

    private boolean scheduleTpa(Warmup state) {
        try {
            Scheduler.get().runNextTick(book.owner(), () -> tickTpa(state));
            return true;
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not schedule a teleport warmup for {}", state.requesterName(), exception);
            return false;
        }
    }

    private static boolean alive(IsoPlayer current, IsoPlayer expected) {
        return current != null && current == expected && !current.isDead();
    }

    private static String username(IsoPlayer player) {
        String username = player.getUsername();
        return username == null || username.isBlank() ? null : username.strip();
    }

    private static boolean sameSession(IsoPlayer player) {
        return player != null && Accounts.online(player.getUsername()).orElse(null) == player;
    }

    /**
     * Handles the random teleport command.
     *
     * @param context command context
     * @return localized reply for the command caller
     */
    private String randomCommand(CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (Restrictions.isJailed(player.getUsername())) {
            return book.text(Restrictions.MSG_JAIL_NOTICE);
        }
        if (context.length() > 0) {
            return book.usage("tpr");
        }
        return randomTeleport(player);
    }

    /**
     * Handles the unstuck command.
     *
     * @param context command context
     * @return localized reply for the command caller
     */
    private String unstuckCommand(CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (Restrictions.isJailed(player.getUsername())) {
            return book.text(Restrictions.MSG_JAIL_NOTICE);
        }
        if (context.length() > 0) {
            return book.usage("unstuck");
        }
        return beginUnstuck(player);
    }

    /**
     * Starts an asynchronous search for a random loaded and safe outside tile inside a town zone.
     * <p>
     * The town zones are snapshotted lazily once per engine, then up to {@code travel.attempts}
     * distinct town samples are tried. Each sample requests its region once and is checked for a
     * bounded number of ticks before the search moves on to the next sample.
     *
     * @param player player to move
     * @return localized reply for the command caller
     */
    private String randomTeleport(IsoPlayer player) {
        if (player == null || player.isDead()) {
            return book.text("landing-failed");
        }
        if (!begin(player)) {
            return book.text("landing-busy");
        }
        try {
            IsoMetaGrid grid = metaGrid();
            if (grid == null || !canTeleportFrom(player)) {
                end(player);
                return book.text("landing-failed");
            }

            List<TownZones.TownSample> samples = TownZones.pick(ThreadLocalRandom.current(),
                    townZones(grid), attempts(), grid::isValidSquare);
            if (samples.isEmpty()) {
                end(player);
                return book.text("landing-random-failed");
            }

            String target = book.text("landing-target-random");
            requestSample(player, samples, 0, 0, target);
            return withTarget(target, true, book.text("landing-random-wait"));
        } catch (RuntimeException exception) {
            end(player);
            LOGGER.warn("Could not start a random teleport for {}", player.getUsername(), exception);
            return book.text("landing-failed");
        }
    }

    /**
     * Lazily copies the town zones of the current map and keeps them for the engine lifetime.
     *
     * @param grid map metadata of the current world
     * @return town zones available for random teleport
     */
    private List<TownZones.TownZone> townZones(IsoMetaGrid grid) {
        if (townZoneCache == null) {
            townZoneCache = TownZones.load(grid);
        }
        return townZoneCache;
    }

    /**
     * Requests the region of one random town sample and schedules its next check.
     *
     * @param player  player being moved
     * @param samples distinct town samples in selection order
     * @param index   sample index
     * @param retry   completed checks for the current sample
     * @param target  localized destination description kept until the arrival
     */
    private void requestSample(IsoPlayer player, List<TownZones.TownSample> samples, int index,
                               int retry, String target) {
        if (!PlayerLookupUtils.isOnline(player) || player.isDead()) {
            end(player);
            return;
        }
        if (Restrictions.isJailed(player.getUsername())) {
            end(player);
            send(player, Restrictions.MSG_JAIL_NOTICE);
            return;
        }
        if (index >= samples.size()) {
            end(player);
            send(player, "landing-random-failed");
            return;
        }
        if (retry == 0) {
            TownZones.TownSample sample = samples.get(index);
            if (!requestArea(sample.x(), sample.y())) {
                end(player);
                send(player, "landing-failed");
                return;
            }
        }
        Scheduler.get().runLaterOnTick(book.owner(), RETRY_DELAY,
                () -> attemptSample(player, samples, index, retry, target));
    }

    /**
     * Checks one random town sample and either retries it, moves to the next sample or teleports.
     *
     * @param player  player being moved
     * @param samples distinct town samples in selection order
     * @param index   sample index
     * @param retry   completed checks for the current sample
     * @param target  localized destination description kept until the arrival
     */
    private void attemptSample(IsoPlayer player, List<TownZones.TownSample> samples, int index,
                               int retry, String target) {
        try {
            if (!PlayerLookupUtils.isOnline(player) || player.isDead()) {
                end(player);
                return;
            }
            if (Restrictions.isJailed(player.getUsername())) {
                end(player);
                send(player, Restrictions.MSG_JAIL_NOTICE);
                return;
            }
            IsoCell cell = cell();
            IsoMetaGrid grid = metaGrid();
            if (cell == null || grid == null || !canTeleportFrom(player)) {
                end(player);
                send(player, "landing-random-failed");
                return;
            }

            TownZones.TownSample sample = samples.get(index);
            IsoGridSquare sampleSquare = cell.getGridSquare(sample.x(), sample.y(), sample.z());
            if (!loaded(sampleSquare)) {
                if (retry + 1 < SAMPLE_RETRIES) {
                    requestSample(player, samples, index, retry + 1, target);
                } else {
                    requestSample(player, samples, index + 1, 0, target);
                }
                return;
            }

            List<IsoZombie> zombies = ZombiePopulationUtils.getLoadedZombies();
            float radius = zombieRadius();
            for (Landing candidate : Landing.area(sample.x(), sample.y(), sample.z(), SEARCH_RADIUS)) {
                if (!sample.zone().contains(candidate.x(), candidate.y(), candidate.z())
                        || !grid.isValidSquare(candidate.x(), candidate.y())) {
                    continue;
                }
                IsoGridSquare square = cell.getGridSquare(candidate.x(), candidate.y(), candidate.z());
                if (square == null || !square.isOutside() || !safe(player, square, true, zombies, radius)) {
                    continue;
                }
                if (teleport(player, square)) {
                    end(player);
                    ChatOutput.send(player, withTarget(target, true,
                            book.text("landing-arrived", square.getX(), square.getY())));
                    return;
                }
            }
            requestSample(player, samples, index + 1, 0, target);
        } catch (RuntimeException exception) {
            end(player);
            LOGGER.warn("Random teleport search failed for {}", player.getUsername(), exception);
            if (PlayerLookupUtils.isOnline(player)) {
                send(player, "landing-failed");
            }
        }
    }

    /**
     * Starts the unstuck delay after recording the player's position and health.
     *
     * @param player player requesting the move
     * @return localized reply for the command caller
     */
    private String beginUnstuck(IsoPlayer player) {
        if (!begin(player)) {
            return book.text("landing-busy");
        }
        if (player.getSquare() == null) {
            end(player);
            return book.text("landing-unstuck-failed");
        }

        Point start = Point.of(player);
        float health = player.getHealth();
        int seconds = unstuckDelay();
        try {
            Scheduler.get().runLaterOnTick(book.owner(), Duration.ofSeconds(seconds),
                    () -> finishUnstuck(player, start, health));
        } catch (RuntimeException exception) {
            end(player);
            LOGGER.warn("Could not schedule unstuck for {}", player.getUsername(), exception);
            return book.text("landing-unstuck-failed");
        }
        return book.text("landing-unstuck-wait", seconds);
    }

    /**
     * Finishes unstuck travel when the player is still online, alive, still and unharmed.
     *
     * @param player player requesting the move
     * @param start  position recorded before the delay
     * @param health health recorded before the delay
     */
    private void finishUnstuck(IsoPlayer player, Point start, float health) {
        try {
            if (!PlayerLookupUtils.isOnline(player) || player.isDead()) {
                return;
            }
            if (player.getHealth() < health || moved(player, start)) {
                send(player, "landing-unstuck-cancelled");
                return;
            }

            IsoMetaGrid grid = metaGrid();
            IsoCell cell = cell();
            if (grid == null || cell == null) {
                send(player, "landing-unstuck-failed");
                return;
            }

            List<IsoZombie> zombies = ZombiePopulationUtils.getLoadedZombies();
            float radius = zombieRadius();
            int x = PZMath.fastfloor(start.x());
            int y = PZMath.fastfloor(start.y());
            int z = PZMath.fastfloor(start.z());
            for (Landing candidate : Landing.nearby(x, y, z, UNSTUCK_RADIUS)) {
                if (!grid.isValidSquare(candidate.x(), candidate.y())) {
                    continue;
                }
                IsoGridSquare square = cell.getGridSquare(candidate.x(), candidate.y(), candidate.z());
                if (!safe(player, square, true, zombies, radius)) {
                    continue;
                }
                if (teleport(player, square)) {
                    send(player, "landing-unstuck-success");
                    return;
                }
            }
            send(player, "landing-unstuck-failed");
        } finally {
            end(player);
        }
    }

    /**
     * Schedules the next bounded attempt to reach an unloaded destination.
     *
     * @param player    player to move
     * @param x         destination tile X
     * @param y         destination tile Y
     * @param z         destination floor level
     * @param remaining attempts left, including the attempt to schedule
     * @param guard     teleport-request guard, or {@code null} for a plain move
     * @param target    localized destination description kept until the arrival
     */
    private void scheduleTravel(IsoPlayer player, int x, int y, int z, int remaining, TpaGuard guard,
                                String target) {
        if (remaining <= 0) {
            end(player);
            if (PlayerLookupUtils.isOnline(player) && !player.isDead()) {
                send(player, "landing-failed");
            }
            return;
        }
        Scheduler.get().runLaterOnTick(book.owner(), RETRY_DELAY,
                () -> attemptTravel(player, x, y, z, remaining, guard, target));
    }

    /**
     * Performs one retry for an unloaded destination and reschedules while squares stay unloaded.
     *
     * @param player    player to move
     * @param x         destination tile X
     * @param y         destination tile Y
     * @param z         destination floor level
     * @param remaining attempts left, including this attempt
     * @param guard     teleport-request guard, or {@code null} for a plain move
     * @param target    localized destination description kept until the arrival
     */
    private void attemptTravel(IsoPlayer player, int x, int y, int z, int remaining, TpaGuard guard,
                               String target) {
        boolean finished = false;
        try {
            if (!PlayerLookupUtils.isOnline(player) || player.isDead()) {
                finished = true;
                return;
            }
            if (guard != null && !guard.valid()) {
                finished = true;
                notifyInterrupted(guard, "travel-tpa-interrupted");
                return;
            }
            if (!canTeleportFrom(player)) {
                finished = true;
                send(player, "landing-failed");
                return;
            }

            IsoGridSquare square = square(x, y, z);
            if (square == null || !loaded(square)) {
                scheduleTravel(player, x, y, z, remaining - 1, guard, target);
                return;
            }

            MoveResult result = travel(player, square, false);
            ChatOutput.send(player, withTarget(target, result.started(), result.message()));
            finished = true;
        } catch (RuntimeException exception) {
            finished = true;
            LOGGER.warn("A teleport retry failed for {}", player.getUsername(), exception);
            if (PlayerLookupUtils.isOnline(player)) {
                send(player, "landing-failed");
            }
        } finally {
            if (finished) {
                end(player);
            }
        }
    }

    /**
     * Moves the player to a loaded square and builds the localized result.
     *
     * @param player player to move
     * @param square loaded destination square
     * @param free   whether other moving objects must be absent
     * @return localized reply together with the start state
     */
    private MoveResult travel(IsoPlayer player, IsoGridSquare square, boolean free) {
        if (!safe(player, square, free, null, 0.0f)) {
            if (!accessible(player, square)) {
                return failed("landing-safehouse");
            }
            return failed("landing-unsafe");
        }
        if (!teleport(player, square)) {
            return failed("landing-failed");
        }
        return new MoveResult(book.text("landing-arrived", square.getX(), square.getY()), true, false);
    }

    /**
     * Checks whether a square can receive the player safely.
     *
     * @param player       player to move
     * @param square       candidate square, possibly {@code null}
     * @param free         whether other moving objects must be absent
     * @param zombies      loaded zombie snapshot, or {@code null} when distance is not checked
     * @param zombieRadius minimum allowed distance from a loaded zombie
     * @return {@code true} if the square is loaded, safe, allowed and free of nearby zombies
     */
    private boolean safe(IsoPlayer player, IsoGridSquare square, boolean free,
                         List<IsoZombie> zombies, float zombieRadius) {
        if (square == null || !loaded(square)) {
            return false;
        }
        if (!square.hasFloor() || square.haveFire() || square.hasFireObject()) {
            return false;
        }
        if (square.isWaterSquare() && !square.hasFloorOverWater()) {
            return false;
        }
        if (square.isVehicleIntersecting() || !square.isFree(free)) {
            return false;
        }
        if (!accessible(player, square)) {
            return false;
        }
        return zombies == null || !zombieNear(zombies, square, zombieRadius);
    }

    /**
     * Checks whether the player may enter the safehouse containing the square.
     *
     * @param player player to move
     * @param square candidate square
     * @return {@code true} if the square is outside safehouses or the player is allowed inside
     */
    private boolean accessible(IsoPlayer player, IsoGridSquare square) {
        SafeHouse safehouse = SafehouseUtils.getAt(square);
        return safehouse == null || SafehouseUtils.isAllowed(safehouse, player);
    }

    /**
     * Checks for a living loaded zombie within the configured radius of the square center.
     *
     * @param zombies loaded zombie snapshot
     * @param square  candidate square
     * @param radius  horizontal radius in tiles
     * @return {@code true} if a zombie is close enough to make the square unsafe
     */
    private boolean zombieNear(List<IsoZombie> zombies, IsoGridSquare square, float radius) {
        float limit = radius * radius;
        float centerX = square.getX() + 0.5f;
        float centerY = square.getY() + 0.5f;
        for (IsoZombie zombie : zombies) {
            if (zombie == null || zombie.isDead() || Math.abs(zombie.getZ() - square.getZ()) > 0.5f) {
                continue;
            }
            float dx = zombie.getX() - centerX;
            float dy = zombie.getY() - centerY;
            if (dx * dx + dy * dy <= limit) {
                return true;
            }
        }
        return false;
    }

    /**
     * Teleports the player to the center of a loaded square.
     * <p>
     * A jailed player is refused here, which covers delayed, random and any other travel that does
     * not stop earlier. The jail check is name based, so a dead sentence holder cannot travel either.
     * The origin is captured before the move and stored only after the teleport utility reported
     * success. The mixin hook is suppressed for this player during the call, so a failed or
     * successful engine move writes at most one backtrack point.
     *
     * @param player player to move
     * @param square destination square
     * @return {@code true} if the move was accepted
     */
    private boolean teleport(IsoPlayer player, IsoGridSquare square) {
        if (player == null || player.isDead()) {
            return false;
        }
        if (Restrictions.isJailed(player.getUsername())) {
            return false;
        }
        Point origin = Point.of(player);
        Places.suppress(player);
        boolean moved;
        try {
            moved = TeleportUtils.teleportPlayer(
                    player, square.getX() + 0.5f, square.getY() + 0.5f, square.getZ());
        } finally {
            Places.release(player);
        }
        if (moved && !sameTile(origin, square)) {
            places.rememberOrigin(player, origin);
        }
        return moved;
    }

    /**
     * Checks whether a captured position already points at the given square.
     *
     * @param point  captured position
     * @param square destination square
     * @return {@code true} if the tile and floor level are the same
     */
    private static boolean sameTile(Point point, IsoGridSquare square) {
        return PZMath.fastfloor(point.x()) == square.getX()
                && PZMath.fastfloor(point.y()) == square.getY()
                && PZMath.fastfloor(point.z()) == square.getZ();
    }

    /**
     * Checks whether the player left the recorded tile.
     *
     * @param player player to check
     * @param start  position recorded before the unstuck delay
     * @return {@code true} if the player changed tile or floor level
     */
    private boolean moved(IsoPlayer player, Point start) {
        Point now = Point.of(player);
        return PZMath.fastfloor(now.x()) != PZMath.fastfloor(start.x())
                || PZMath.fastfloor(now.y()) != PZMath.fastfloor(start.y())
                || PZMath.fastfloor(now.z()) != PZMath.fastfloor(start.z());
    }

    /**
     * Resolves a loaded square.
     *
     * @param x tile X
     * @param y tile Y
     * @param z floor level
     * @return square, or {@code null} when the cell or square is unavailable
     */
    private IsoGridSquare square(int x, int y, int z) {
        IsoCell cell = cell();
        return cell == null ? null : cell.getGridSquare(x, y, z);
    }

    /**
     * Checks whether a square belongs to a loaded chunk.
     *
     * @param square square to check, possibly {@code null}
     * @return {@code true} if the square exists and its owning chunk is loaded
     */
    private boolean loaded(IsoGridSquare square) {
        IsoChunk chunk = square == null ? null : square.getChunk();
        return chunk != null && chunk.loaded;
    }

    /**
     * Requests an important area with one bounded retry.
     * <p>
     * At the global limit {@code updateOrAdd} evicts a random area and returns {@code null},
     * so the region was not registered. A single immediate retry fills the freed slot; doing
     * this only once keeps global requests bounded while covering that eviction case.
     *
     * @param x region tile X
     * @param y region tile Y
     * @return {@code true} if the region was registered by either request
     */
    private static boolean requestArea(int x, int y) {
        ImportantAreaManager manager = ImportantAreaManager.getInstance();
        return manager.updateOrAdd(x, y) != null || manager.updateOrAdd(x, y) != null;
    }

    /**
     * Checks whether the player can be moved according to the teleport preconditions.
     * <p>
     * The source square must belong to a loaded chunk and still be the current square of the
     * world cell, matching the checks performed by the Avrix teleport utilities.
     *
     * @param player player to check
     * @return {@code true} if the player's source square is active
     */
    private boolean canTeleportFrom(IsoPlayer player) {
        IsoCell cell = cell();
        IsoGridSquare source = player == null ? null : player.getSquare();
        return cell != null && source != null && loaded(source)
                && cell.getGridSquare(source.getX(), source.getY(), source.getZ()) == source;
    }

    /**
     * Resolves the current world cell.
     *
     * @return current cell, or {@code null} when no world is loaded
     */
    private IsoCell cell() {
        return IsoWorld.instance == null ? null : IsoWorld.instance.getCell();
    }

    /**
     * Resolves map metadata.
     *
     * @return map metadata, or {@code null} when no world is loaded
     */
    private IsoMetaGrid metaGrid() {
        return IsoWorld.instance == null ? null : IsoWorld.instance.getMetaGrid();
    }

    /**
     * Marks a player as having a travel operation in progress.
     *
     * @param player target player
     * @return {@code false} if the player already has an operation in progress
     */
    private boolean begin(IsoPlayer player) {
        return pending.add(player);
    }

    /**
     * Clears the in-progress marker of a player.
     *
     * @param player target player
     */
    private void end(IsoPlayer player) {
        pending.remove(player);
    }

    /**
     * Sends a localized chat message to a player.
     *
     * @param player player to notify
     * @param key    message key
     * @param values placeholder values
     */
    private void send(IsoPlayer player, String key, Object... values) {
        ChatOutput.send(player, book.text(key, values));
    }

    /**
     * Reads a bounded travel setting and stores its default when the node is virtual.
     *
     * @param key      configuration key under {@code travel}
     * @param fallback default value
     * @param minimum  inclusive minimum
     * @param maximum  inclusive maximum
     * @return configured value clamped to the supported range
     */
    private int setting(String key, int fallback, int minimum, int maximum) {
        CommentedConfigurationNode node = book.root().node("travel", key);
        if (node.virtual()) {
            node.raw(fallback);
        }
        return Math.max(minimum, Math.min(maximum, node.getInt(fallback)));
    }

    /**
     * Returns the bounded number of random map samples for the random teleport command.
     *
     * @return number of distinct samples
     */
    private int attempts() {
        return setting("attempts", 5, 1, 10);
    }

    /**
     * Returns the unstuck delay in seconds.
     *
     * @return delay before unstuck travel, from zero to sixty seconds
     */
    private int unstuckDelay() {
        return setting("unstuck-delay", 5, 0, 60);
    }

    /**
     * Returns the minimum distance from loaded zombies for random and unstuck travel.
     *
     * @return horizontal zombie radius in tiles
     */
    private float zombieRadius() {
        return setting("zombie-radius", 16, 0, 64);
    }

    /**
     * Resolves travel settings once so generated defaults are saved with the command configuration.
     */
    private void initializeSettings() {
        attempts();
        unstuckDelay();
        zombieRadius();
    }

    /**
     * Immutable state of one accepted teleport request waiting for its warmup delay.
     *
     * @param requester       player being teleported
     * @param requesterName   requester name used for session and message lookup
     * @param recipient       player whose position is the destination
     * @param recipientName   recipient name used for session and message lookup
     * @param start           requester position captured when the delay started
     * @param startedNanos    monotonic start time in nanoseconds
     * @param permissionCheck re-evaluates the configured tpa permission for both players
     */
    private record Warmup(IsoPlayer requester, String requesterName, IsoPlayer recipient,
                          String recipientName, Point start, long startedNanos,
                          Predicate<IsoPlayer> permissionCheck) {
    }

    /**
     * Identity and permission guard re-evaluated before a delayed teleport request move.
     *
     * @param requester       requester observed when the request was accepted
     * @param requesterName   requester name used for the session lookup
     * @param recipient       recipient observed when the request was accepted
     * @param recipientName   recipient name used for the session lookup
     * @param permissionCheck re-evaluates the configured permission for both players
     */
    private record TpaGuard(IsoPlayer requester, String requesterName, IsoPlayer recipient,
                            String recipientName, Predicate<IsoPlayer> permissionCheck) {

        /**
         * Re-resolves both players and validates their identity and permission.
         *
         * @return {@code true} when both players are still the same online, permitted players
         */
        private boolean valid() {
            IsoPlayer currentRequester = Accounts.online(requesterName).orElse(null);
            IsoPlayer currentRecipient = Accounts.online(recipientName).orElse(null);
            return alive(currentRequester, requester)
                    && alive(currentRecipient, recipient)
                    && permissionCheck.test(currentRequester)
                    && permissionCheck.test(currentRecipient);
        }
    }

    /**
     * Registers the default travel messages.
     */
    private void defaults() {
        book.messages(Map.ofEntries(
                Map.entry("landing-unset", "No travel destination is set."),
                Map.entry("landing-busy", "Another teleport is already in progress."),
                Map.entry("landing-out-of-bounds", "The destination is outside the map."),
                Map.entry("landing-unsafe", "The destination is not safe."),
                Map.entry("landing-safehouse", "You are not allowed to enter that safehouse."),
                Map.entry("landing-target-back", "Previous location"),
                Map.entry("landing-target-home", "Home \"{0}\""),
                Map.entry("landing-target-home-default", "Home"),
                Map.entry("landing-target-home-other", "Home \"{1}\" of {0}"),
                Map.entry("landing-target-home-other-default", "Home of {0}"),
                Map.entry("landing-target-player", "Player {0}"),
                Map.entry("landing-target-random", "Random town location"),
                Map.entry("landing-target-safehouse", "Safehouse"),
                Map.entry("landing-target-spawn", "Spawn"),
                Map.entry("landing-target-warp", "Warp \"{0}\""),
                Map.entry("landing-wait", "Preparing the destination, please wait."),
                Map.entry("landing-arrived", "Teleported to {0}, {1}."),
                Map.entry("landing-failed", "Teleport failed."),
                Map.entry("landing-random-wait", "Searching for a safe landing spot in a town."),
                Map.entry("landing-random-failed", "No safe landing spot was found in a town."),
                Map.entry("landing-unstuck-wait", "Stand still for {0} second(s) to get unstuck."),
                Map.entry("landing-unstuck-success", "You were moved to a nearby safe spot."),
                Map.entry("landing-unstuck-failed", "No safe spot was found nearby."),
                Map.entry("landing-unstuck-cancelled", "Unstuck cancelled because you moved or took damage.")
        ));
    }
}
