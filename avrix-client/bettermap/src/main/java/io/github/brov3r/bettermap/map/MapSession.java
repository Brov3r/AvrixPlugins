package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Person;
import io.github.brov3r.bettermap.map.MapScene.Place;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;
import io.github.brov3r.bettermap.map.PreviewDiscovery.Band;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds shared map state and the independent main and mini-map cameras.
 */
final class MapSession {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapSession.class);
    static final double MAIN_SCALE = 1.15;
    private static final double MINI_SCALE = 0.62;
    private static final double BLOCK_SIZE = 32.0;
    private static final double AXIS_TIE_EPSILON = 1e-12;
    private static final double ROUTE_RECALC_DISTANCE = 10.0;
    private static final double STOP_REACHED_DISTANCE = 4.0;
    private static final double GUIDANCE_LOOKAHEAD = 8.0;
    private static final int MAX_STOPS = 16;
    private static final int MAX_MANUAL_PINS = 4094;
    private static final int MAX_AUTOMATIC_PINS = 2;
    private static final int MAX_PINGS = 8;
    private static final int MIN_FLOOR = -32;
    private static final int MAX_FLOOR = 31;
    private static final Pattern MAP_COORDINATES = Pattern.compile("(?i)x\\s+([^,\\s]+),?\\s+y\\s+(\\S+)");

    private final Function<String, String> labels;
    private MapScene scene;
    private final PreviewDiscovery discovery;
    private final MapJournal journal = new MapJournal();
    private MapContext context = MapContext.empty();
    private Integer manualFloor;
    private Category pinFilter;
    private MapProfile cachedProfile;
    private MapJournal.State cachedProfileJournalState;
    private Point player;
    private List<Area> fogAreas;
    private WorldFog worldFog;
    private List<Road> network;
    private List<Road> visibleRoads;
    private final MapCamera mainCamera;
    private final MapCamera miniCamera;
    private RoadRouter router;
    private RoadRouter fullRouter;
    private StreetGraph.Barriers barriers;
    private final List<Boolean> fogLegs = new ArrayList<>();
    private final Set<Layer> visibleLayers = Layer.defaults();
    private final List<Pin> pins = new ArrayList<>();
    private final List<Point> activeRoute = new ArrayList<>();
    private final List<Point> routeView = Collections.unmodifiableList(activeRoute);
    private List<Point> cachedRouteSnapshot;
    private boolean routeDistanceCached;
    private double cachedRouteDistance;
    private RouteMatch cachedRouteMatch;
    private boolean routeMatchCached;
    private final List<Point> stops = new ArrayList<>();
    private Point routeOrigin;
    private boolean routeNeedsRecalculation;
    private Theme theme = Theme.CLASSIC;

    /**
     * Map layers that can be toggled in the map views.
     */
    enum Layer {
        /** Building outlines. */
        BUILDINGS,
        /** Road lines. */
        ROADS,
        /** Street labels. */
        STREETS,
        /** Named places. */
        PLACES,
        /** Player markers. */
        PLAYERS,
        /** User pins. */
        PINS,
        /** Active route overlay. */
        ROUTE,
        /** User map drawings. */
        DRAWINGS,
        /** Player trail. */
        TRAIL,
        /** Map HUD overlays. */
        HUD,
        /** Building rooms. */
        ROOMS,
        /** Vehicle markers. */
        VEHICLES,
        /** Map zones. */
        ZONES,
        /** Map symbols. */
        SYMBOLS,
        /** Map pings. */
        PINGS,
        /** Living zombies in sight. */
        ZOMBIES,
        /** Living animals in sight. */
        ANIMALS;

        static EnumSet<Layer> defaults() {
            return EnumSet.complementOf(EnumSet.of(TRAIL, ZOMBIES, ANIMALS));
        }
    }

    /**
     * Visual themes available for the map views.
     */
    enum Theme {
        /** Classic parchment map colors. */
        CLASSIC,
        /** Clean modern map colors. */
        MODERN,
        /** Dark map colors. */
        DARK,
        /** Military-style map colors. */
        MILITARY
    }

    /**
     * Pin category with four manual values and two automatic replacements.
     */
    enum Category {
        /** Manual general-purpose pin. */
        GENERAL,
        /** Manual home pin. */
        HOME,
        /** Manual supplies pin. */
        SUPPLIES,
        /** Manual danger pin. */
        DANGER,
        /** Automatic death marker. */
        DEATH,
        /** Automatic parking marker. */
        PARKING
    }

    /**
     * User-placed map pin.
     *
     * @param name display name of the pin
     * @param point map position of the pin
     * @param category pin category
     */
    record Pin(String name, Point point, Category category) {
        /**
         * Creates a pin in the general category.
         *
         * @param name display name of the pin
         * @param point map position of the pin
         */
        Pin(String name, Point point) {
            this(name, point, Category.GENERAL);
        }
    }

    private record RouteMatch(int segmentIndex, double parameter, Point point, double remaining) {
    }

    /**
     * Creates a session from the supplied scene without preview discovery state.
     *
     * @param scene map scene rendered by the session
     * @throws IllegalStateException if the scene has no local player
     */
    MapSession(MapScene scene) {
        this(scene, null);
    }

    /**
     * Creates a session from the supplied scene with optional preview discovery state.
     *
     * @param scene map scene rendered by the session
     * @param discovery preview map-item discovery state, or null to disable preview discovery
     * @throws IllegalStateException if the scene has no local player
     */
    MapSession(MapScene scene, PreviewDiscovery discovery) {
        this(scene, discovery, null);
    }

    MapSession(MapScene scene, PreviewDiscovery discovery, Function<String, String> labels) {
        this.labels = labels;
        this.scene = scene;
        this.discovery = discovery;
        this.player = requireLocalPlayer(scene);
        this.fogAreas = collectFogAreas(scene);
        this.mainCamera = new MapCamera(player.x(), player.y(), MAIN_SCALE);
        this.miniCamera = new MapCamera(player.x(), player.y(), MINI_SCALE);
        mainCamera.setAngle(0.0);
        miniCamera.setAngle(0.0);
    }

    /**
     * Returns the scene rendered by this session.
     *
     * @return the shared map scene
     */
    MapScene scene() {
        return scene;
    }

    /**
     * Returns the session map journal.
     *
     * @return map journal bound to this session
     */
    MapJournal journal() {
        return journal;
    }

    /**
     * Updates the immutable map context used for details, notes, pings and permissions.
     *
     * @param value latest map context, or null to reset to the empty context
     */
    void updateContext(MapContext value) {
        context = value == null ? MapContext.empty() : value;
    }

    /**
     * Returns the current immutable map context.
     *
     * @return current map context, empty before any context update
     */
    MapContext detailsContext() {
        return context;
    }

    /**
     * Simulates a map context request locally for the preview without touching game state.
     *
     * @param action requested action; ping and share actions update local context, others are ignored
     */
    void simulate(MapContext.Request action) {
        if (action == null || action.action() == null) {
            return;
        }
        MapContext.Action type = action.action();
        if (type == MapContext.Action.PING_FACTION || type == MapContext.Action.PING_HOUSE) {
            if (action.point() == null) {
                return;
            }
            long now = System.nanoTime();
            List<MapPing> active = new ArrayList<>();
            for (MapPing ping : context.pings()) {
                if (ping != null && ping.isActive(now)) {
                    active.add(ping);
                }
            }
            int keepFrom = Math.max(0, active.size() - (MAX_PINGS - 1));
            List<MapPing> updated = new ArrayList<>(Math.min(MAX_PINGS, active.size() + 1));
            for (int index = keepFrom; index < active.size(); index++) {
                updated.add(active.get(index));
            }
            String author = labels == null ? "You" : labels.apply("preview.you");
            updated.add(new MapPing(author, action.point(), now + MapPing.LIFETIME_NANOS));
            context = new MapContext(context.details(), context.notes(), List.copyOf(updated),
                    context.permissions(), context.factionPing(), context.housePing(),
                    context.factionNotes(), context.houseNotes(), context.people());
        } else if (type == MapContext.Action.SHARE_FACTION || type == MapContext.Action.SHARE_HOUSE) {
            List<MapNote> updated = new ArrayList<>(context.notes());
            updated.add(new MapNote(action.text(), action.point(), false, true));
            context = new MapContext(context.details(), List.copyOf(updated), context.pings(),
                    context.permissions(), context.factionPing(), context.housePing(),
                    context.factionNotes(), context.houseNotes(), context.people());
        }
    }

    /**
     * Returns the manually selected floor, or the player floor in automatic mode.
     *
     * @return active map floor level
     */
    int floor() {
        return manualFloor != null ? manualFloor : context.details().floor();
    }

    /**
     * Shifts the floor away from automatic mode, clamped to the supported floor range.
     *
     * @param delta floor change to apply
     */
    void shiftFloor(int delta) {
        long base = manualFloor != null ? manualFloor : floor();
        long shifted = base + delta;
        manualFloor = (int) Math.max(MIN_FLOOR, Math.min(MAX_FLOOR, shifted));
    }

    /**
     * Returns floor selection to automatic player-floor tracking.
     */
    void followFloor() {
        manualFloor = null;
    }

    /**
     * Reports whether floor selection follows the player floor automatically.
     *
     * @return true when no manual floor override is active
     */
    boolean automaticFloor() {
        return manualFloor == null;
    }

    Category pinFilter() {
        return pinFilter;
    }

    void pinFilter(Category category) {
        pinFilter = category;
    }

    /**
     * Builds or returns the cached restorable profile snapshot for the supplied layout state.
     *
     * @param layout minimap layout state applied by the widget
     * @return immutable profile snapshot, cached while session state is unchanged
     * @throws IllegalArgumentException if the layout or current profile state is invalid
     */
    MapProfile profile(MiniLayout.State layout) {
        MapJournal.State journalState = journal.state();
        if (cachedProfile != null
                && cachedProfile.view().scale() == mainCamera.scale()
                && cachedProfile.view().angle() == mainCamera.angle()
                && Objects.equals(cachedProfile.view().floor(), manualFloor)
                && cachedProfile.view().filter() == pinFilter
                && cachedProfile.theme() == theme
                && cachedProfile.layers().equals(visibleLayers)
                && cachedProfile.layout().equals(layout)
                && cachedProfileJournalState == journalState) {
            return cachedProfile;
        }
        MapProfile.View view = new MapProfile.View(mainCamera.scale(), mainCamera.angle(), manualFloor, pinFilter);
        cachedProfile = new MapProfile(theme, visibleLayers, pins, layout, journalState, view);
        cachedProfileJournalState = journalState;
        return cachedProfile;
    }

    /**
     * Restores profile state without applying widget-owned layout or context state.
     *
     * @param profile profile snapshot to restore, ignored when null
     */
    void restore(MapProfile profile) {
        if (profile == null) {
            return;
        }
        theme = profile.theme();
        mainCamera.setScale(profile.view().scale());
        mainCamera.setAngle(profile.view().angle());
        manualFloor = profile.view().floor();
        pinFilter = profile.view().filter();
        visibleLayers.clear();
        visibleLayers.addAll(profile.layers());
        restorePins(profile.pins());
        journal.restore(profile.journal());
        cachedProfile = null;
        cachedProfileJournalState = null;
    }

    /**
     * Returns the active live world fog snapshot, or null for demo and standalone sessions.
     *
     * @return current live world fog snapshot, or null when not driven by a live world
     */
    WorldFog worldFog() {
        return worldFog;
    }

    /**
     * Updates the live world source on the render thread without resetting user state.
     *
     * @param latest latest world map scene
     * @param fog latest live world fog snapshot
     * @param position current local player position
     * @param follow true to keep the mini-map camera centered on the player
     * @return the destination reached on this update, or null if no route was completed
     */
    Point updateWorld(MapScene latest, WorldFog fog, Point position, boolean follow) {
        WorldFog previousFog = worldFog;
        boolean sceneChanged = latest != scene;
        boolean firstLive = previousFog == null;
        boolean knowledgeChanged = firstLive || !fog.sameKnowledge(previousFog);
        boolean boundsChanged = previousFog != null && boundsChanged(previousFog, fog);
        boolean playerMoved = !player.equals(position);
        scene = latest;
        if (playerMoved) {
            resetRouteMatchCache();
        }
        player = position;
        worldFog = fog;
        if (sceneChanged) {
            fogAreas = collectFogAreas(latest);
        }
        if (sceneChanged || firstLive) {
            network = null;
            barriers = null;
            fullRouter = null;
        }
        if (sceneChanged || knowledgeChanged) {
            visibleRoads = null;
            router = null;
        }
        if (follow) {
            miniCamera.center(position.x(), position.y());
        }
        Point arrived = dropReachedStops();
        if (arrived != null) {
            return arrived;
        }
        boolean preservePanRoute = boundsChanged && !playerMoved
                && !routeNeedsRecalculation && !activeRoute.isEmpty()
                && routeEndpointsInsideSnapshot() && routeWithinKnownSnapshot();
        if (!preservePanRoute) {
            updateRouteAfterWorldChange(sceneChanged || knowledgeChanged);
        }
        return null;
    }

    private static boolean boundsChanged(WorldFog previous, WorldFog current) {
        return previous.left() != current.left()
                || previous.top() != current.top()
                || previous.right() != current.right()
                || previous.bottom() != current.bottom();
    }

    /**
     * Returns one of the independent map cameras.
     *
     * @param mini whether to return the mini-map camera instead of the main camera
     * @return the requested camera
     */
    MapCamera camera(boolean mini) {
        return mini ? miniCamera : mainCamera;
    }

    /**
     * Returns the position of the first local player in the scene.
     *
     * @return local player map position
     */
    Point player() {
        return player;
    }

    /**
     * Reports whether a map layer is currently visible.
     *
     * @param layer layer to inspect
     * @return true when the layer is visible
     */
    boolean visible(Layer layer) {
        return visibleLayers.contains(layer);
    }

    /**
     * Toggles visibility of a map layer.
     *
     * @param layer layer to show or hide
     */
    void toggle(Layer layer) {
        if (!visibleLayers.remove(layer)) {
            visibleLayers.add(layer);
        }
        if (layer == Layer.DRAWINGS && !visible(layer)) {
            journal.tool(MapJournal.Tool.PAN);
        }
    }

    void showLayer(Layer layer) {
        visibleLayers.add(layer);
    }

    void selectTool(MapJournal.Tool tool) {
        if (tool == MapJournal.Tool.DRAW || tool == MapJournal.Tool.RULER) {
            showLayer(Layer.DRAWINGS);
        }
        journal.tool(tool);
    }

    /**
     * Returns the current visual theme.
     *
     * @return active map theme
     */
    Theme theme() {
        return theme;
    }

    /**
     * Advances the visual theme to the next value in enum order.
     */
    void cycleTheme() {
        Theme[] themes = Theme.values();
        theme = themes[(theme.ordinal() + 1) % themes.length];
    }

    /**
     * Returns an unmodifiable live view of the session pins.
     *
     * @return unmodifiable pin list
     */
    List<Pin> pins() {
        return Collections.unmodifiableList(pins);
    }

    /**
     * Adds a general-category pin, generating a unique name when the supplied name is blank.
     *
     * @param name requested pin name, or blank for an automatic name
     * @param point map position for the pin
     * @return the added pin, or null when the manual pin limit is reached
     */
    Pin addPin(String name, Point point) {
        return addPin(name, point, Category.GENERAL);
    }

    /**
     * Adds a categorized pin, generating a unique name when the supplied name is blank.
     *
     * @param name requested pin name, or blank for an automatic name
     * @param point map position for the pin
     * @param category pin category, or null for general
     * @return the added pin, or null when the profile pin limit is reached
     */
    Pin addPin(String name, Point point, Category category) {
        Category resolvedCategory = category == null ? Category.GENERAL : category;
        if (!canAddPin(resolvedCategory)) {
            LOGGER.warn("Pin limit reached; refusing to add a new pin");
            return null;
        }
        String resolvedName = name == null ? "" : name.trim();
        if (resolvedName.isEmpty()) {
            resolvedName = nextPinName();
        }
        Pin pin = new Pin(resolvedName, point, resolvedCategory);
        pins.add(pin);
        cachedProfile = null;
        if (!isAutomatic(resolvedCategory)) {
            showLayer(Layer.PINS);
        }
        return pin;
    }

    /**
     * Cycles a manual pin through the four manual categories; automatic pins are unchanged.
     *
     * @param pin pin to cycle
     */
    void cycleCategory(Pin pin) {
        int index = pins.indexOf(pin);
        if (index < 0) {
            return;
        }
        Pin current = pins.get(index);
        Category next;
        if (current.category() == Category.GENERAL) {
            next = Category.HOME;
        } else if (current.category() == Category.HOME) {
            next = Category.SUPPLIES;
        } else if (current.category() == Category.SUPPLIES) {
            next = Category.DANGER;
        } else if (current.category() == Category.DANGER) {
            next = Category.GENERAL;
        } else {
            return;
        }
        pins.set(index, new Pin(current.name(), current.point(), next));
        cachedProfile = null;
    }

    /**
     * Replaces the single automatic death or parking pin with a new marker.
     *
     * @param category automatic category, other categories are ignored
     * @param point map position for the automatic marker
     */
    void automatic(Category category, Point point) {
        if (point == null || !isAutomatic(category)) {
            return;
        }
        boolean hasCategory = false;
        int otherAutomatic = 0;
        for (Pin pin : pins) {
            if (pin.category() == category) {
                hasCategory = true;
            } else if (isAutomatic(pin.category())) {
                otherAutomatic++;
            }
        }
        if ((!hasCategory && pins.size() >= MAX_MANUAL_PINS + MAX_AUTOMATIC_PINS)
                || otherAutomatic + 1 > MAX_AUTOMATIC_PINS) {
            LOGGER.warn("Automatic pin limit reached; refusing to add {}", category);
            return;
        }
        pins.removeIf(pin -> pin.category() == category);
        String name = category == Category.DEATH ? "Last death" : "Parked car";
        pins.add(new Pin(name, point, category));
        cachedProfile = null;
    }

    /**
     * Replaces all current pins with the supplied pin values.
     *
     * @param values pins to restore, or null to clear pins
     */
    void restorePins(List<Pin> values) {
        List<Pin> copy = values == null ? List.of() : List.copyOf(values);
        pins.clear();
        pins.addAll(copy);
        cachedProfile = null;
    }

    private boolean canAddPin(Category category) {
        int manual = 0;
        int automatic = 0;
        for (Pin pin : pins) {
            if (isAutomatic(pin.category())) {
                automatic++;
            } else {
                manual++;
            }
        }
        if (isAutomatic(category)) {
            return automatic < MAX_AUTOMATIC_PINS && pins.size() < MAX_MANUAL_PINS + MAX_AUTOMATIC_PINS;
        }
        return manual < MAX_MANUAL_PINS;
    }

    private static boolean isAutomatic(Category category) {
        return category == Category.DEATH || category == Category.PARKING;
    }

    /**
     * Removes a pin matching the supplied pin value.
     *
     * @param pin pin to remove
     */
    void removePin(Pin pin) {
        if (pins.remove(pin)) {
            cachedProfile = null;
        }
    }

    /**
     * Builds a route to a selected destination, including unexplored locations in the live map window.
     *
     * @param target destination map point
     * @return true when the target is available and a route was found
     */
    boolean navigate(Point target) {
        clearRoute();
        if (!canNavigate(target)) {
            return false;
        }
        boolean throughFog = !known(target);
        List<Point> found = computeRoute(player, target, throughFog);
        if (found.isEmpty()) {
            return false;
        }
        fogLegs.add(throughFog);
        activeRoute.addAll(found);
        showLayer(Layer.ROUTE);
        resetRouteCaches();
        stops.add(target);
        routeOrigin = player;
        routeNeedsRecalculation = false;
        return true;
    }

    /**
     * Appends a route stop, or navigates when no route exists yet.
     *
     * @param point destination point to append
     * @return true when the stop was added, false when invalid, unreachable or over the limit
     */
    boolean appendStop(Point point) {
        if (stops.isEmpty()) {
            return navigate(point);
        }
        if (stops.size() >= MAX_STOPS || activeRoute.isEmpty() || !canNavigate(point)) {
            return false;
        }
        Point last = stops.get(stops.size() - 1);
        if (last.equals(point) || !canNavigate(last)) {
            return false;
        }
        boolean throughFog = !known(point) || !known(last);
        List<Point> leg = computeRoute(last, point, throughFog);
        if (leg.isEmpty()) {
            return false;
        }
        fogLegs.add(throughFog);
        appendDistinct(activeRoute, leg);
        showLayer(Layer.ROUTE);
        resetRouteCaches();
        stops.add(point);
        return true;
    }

    /**
     * Returns an unmodifiable live view of active route stops in order.
     *
     * @return unmodifiable stop list
     */
    List<Point> stops() {
        return Collections.unmodifiableList(stops);
    }

    /**
     * Keeps the HUD anchored to a world location while the route geometry is recalculated.
     *
     * @param guide explicit destination selected by the player, or null for automatic guidance
     * @return the selected destination, the next remaining stop, or null without a target
     */
    Point hudTarget(Point guide) {
        if (guide != null) {
            return guide;
        }
        return stops.isEmpty() ? null : stops.getFirst();
    }

    /**
     * Clears the active route, stops and destination.
     */
    void clearRoute() {
        activeRoute.clear();
        resetRouteCaches();
        stops.clear();
        fogLegs.clear();
        routeOrigin = null;
        routeNeedsRecalculation = false;
    }

    /**
     * Returns the unmodifiable live view of the active route.
     *
     * @return unmodifiable live route view; empty when no route is active
     */
    List<Point> route() {
        return routeView;
    }

    /**
     * Returns an immutable route snapshot cached until the route geometry changes.
     *
     * @return cached unmodifiable copy of the active route
     */
    List<Point> routeSnapshot() {
        if (cachedRouteSnapshot == null) {
            cachedRouteSnapshot = List.copyOf(activeRoute);
        }
        return cachedRouteSnapshot;
    }

    /**
     * Returns the full length of the active route, cached until its geometry changes.
     *
     * @return total active route length, or zero without a route
     */
    double routeDistance() {
        if (!routeDistanceCached) {
            cachedRouteDistance = RoadRouter.distance(activeRoute);
            routeDistanceCached = true;
        }
        return cachedRouteDistance;
    }

    /**
     * Returns the nearest upcoming route guidance point with a small lookahead, or null without a route.
     *
     * @return guidance point ahead along the route, or null when the route is empty
     */
    Point guidance() {
        RouteMatch match = routeMatch();
        if (match == null) {
            return null;
        }
        if (activeRoute.size() == 1) {
            return match.point();
        }
        if (match.remaining() <= GUIDANCE_LOOKAHEAD) {
            return activeRoute.get(activeRoute.size() - 1);
        }
        Point a = activeRoute.get(match.segmentIndex() - 1);
        Point b = activeRoute.get(match.segmentIndex());
        double segmentLength = distance(a, b);
        double available = (1.0 - match.parameter()) * segmentLength;
        if (segmentLength > 0.0 && GUIDANCE_LOOKAHEAD <= available) {
            double t = match.parameter() + GUIDANCE_LOOKAHEAD / segmentLength;
            return new Point(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t);
        }
        double lead = GUIDANCE_LOOKAHEAD - available;
        for (int index = match.segmentIndex() + 1; index < activeRoute.size(); index++) {
            Point from = activeRoute.get(index - 1);
            Point to = activeRoute.get(index);
            double length = distance(from, to);
            if (length > 0.0 && lead <= length) {
                double t = lead / length;
                return new Point(from.x() + (to.x() - from.x()) * t,
                        from.y() + (to.y() - from.y()) * t);
            }
            lead -= length;
        }
        return activeRoute.get(activeRoute.size() - 1);
    }

    /**
     * Returns the remaining route length from the player's nearest route point to the destination.
     *
     * @return remaining route length, or zero without a route
     */
    double remaining() {
        RouteMatch match = routeMatch();
        return match == null ? 0.0 : match.remaining();
    }

    /**
     * Resets one camera to the player position with zero rotation.
     *
     * @param mini whether to recenter the mini-map camera instead of the main camera
     */
    void recenter(boolean mini) {
        MapCamera selected = camera(mini);
        selected.center(player.x(), player.y());
        selected.setAngle(0.0);
    }

    /**
     * Returns the cached immutable preview discovery band snapshot.
     *
     * @return unmodifiable discovery bands, or an empty list when no discovery is configured
     */
    List<Band> bands() {
        if (worldFog != null) {
            return worldFog.bands();
        }
        return discovery == null ? List.of() : discovery.bands();
    }

    /**
     * Reads the selected preview map item, revealing its blocks and centering both cameras without changing zoom.
     *
     * @param stash true for the stash map, false for the town map
     */
    void readMap(boolean stash) {
        if (discovery == null) {
            return;
        }
        discovery.read(stash);
        double centerX = discovery.centerX(stash);
        double centerY = discovery.centerY(stash);
        mainCamera.center(centerX, centerY);
        miniCamera.center(centerX, centerY);
    }

    /**
     * Reports whether the selected preview map item has been read.
     *
     * @param stash true for the stash map, false for the town map
     * @return true when discovery is configured and the selected map item was read
     */
    boolean mapRead(boolean stash) {
        return discovery != null && discovery.mapRead(stash);
    }

    /**
     * Reports whether a point is outside static fog polygons and hidden discovery blocks.
     *
     * @param point point to test
     * @return false when the point lies inside any fog polygon or unknown discovery block, otherwise true
     */
    boolean known(Point point) {
        if (worldFog != null) {
            return worldFog.known(point);
        }
        if (discovery != null && discovery.hidden(point.x(), point.y())) {
            return false;
        }
        for (Area area : fogAreas) {
            if (containsPoint(area.points(), point)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Resolves coordinates or searches places, pins and roads by name.
     *
     * @param query coordinate pair or name fragment to search for
     * @return matching map point, or null when nothing matches
     */
    Point find(String query) {
        if (query == null) {
            return null;
        }
        String trimmed = query.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String[] parts = coordinateParts(trimmed);
        if (parts != null) {
            try {
                double x = Double.parseDouble(parts[0]);
                double y = Double.parseDouble(parts[1]);
                if (Double.isFinite(x) && Double.isFinite(y) && inIntRange(x) && inIntRange(y)) {
                    return new Point(x, y);
                }
                return null;
            } catch (NumberFormatException ignored) {
                // The pair is a name query rather than numeric coordinates.
            }
        }
        return findByName(trimmed);
    }

    private static Point requireLocalPlayer(MapScene scene) {
        for (Person person : scene.people()) {
            if (person.local()) {
                return person.point();
            }
        }
        throw new IllegalStateException("Map scene must contain a local player");
    }

    private static List<Area> collectFogAreas(MapScene scene) {
        List<Area> fog = new ArrayList<>();
        for (Area area : scene.areas()) {
            if (area.kind() == Kind.FOG) {
                fog.add(area);
            }
        }
        return List.copyOf(fog);
    }

    private static boolean inIntRange(double value) {
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
    }

    boolean canNavigate(Point point) {
        return point != null && (worldFog != null ? worldFog.contains(point) : known(point));
    }

    boolean routeThroughFog() {
        return fogLegs.contains(true);
    }

    private List<Point> computeRoute(Point start, Point end, boolean throughFog) {
        List<Point> found;
        if (worldFog != null) {
            if (!worldFog.contains(start) || !worldFog.contains(end)) {
                return List.of();
            }
            if (throughFog) {
                if (fullRouter == null) {
                    fullRouter = new RoadRouter(streetNetwork());
                }
                found = fullRouter.connectedRoute(start, end, (a, b) ->
                        worldFog.contains(a) && worldFog.contains(b) && clearApproach(a, b));
            } else {
                found = liveRouter().connectedRoute(start, end, (a, b) ->
                        segmentKnown(a, b, worldFog) && clearApproach(a, b));
            }
            if (found.isEmpty()) {
                found = LocalRoute.find(scene, worldFog, start, end, throughFog);
            }
        } else {
            found = demoRouter().route(start, end);
        }
        return found == null ? List.of() : found;
    }

    private boolean clearApproach(Point from, Point to) {
        if (from.equals(to)) {
            return true;
        }
        if (barriers == null) {
            barriers = new StreetGraph.Barriers(scene.areas());
        }
        return barriers.allows(from, to);
    }

    private RoadRouter demoRouter() {
        if (router == null) {
            router = new RoadRouter(scene.roads());
        }
        return router;
    }

    private RoadRouter liveRouter() {
        List<Road> roads = liveVisibleRoads();
        if (router == null) {
            router = new RoadRouter(roads);
        }
        return router;
    }

    private List<Road> roadsForSearch() {
        return worldFog == null ? scene.roads() : liveVisibleRoads();
    }

    private List<Road> streetNetwork() {
        if (network == null) {
            network = StreetGraph.connect(scene);
        }
        return network;
    }

    private List<Road> liveVisibleRoads() {
        if (visibleRoads == null) {
            visibleRoads = sliceVisibleRoads(streetNetwork(), worldFog);
        }
        return visibleRoads;
    }

    private Point dropReachedStops() {
        while (!stops.isEmpty() && distance(player, stops.getFirst()) <= STOP_REACHED_DISTANCE) {
            if (stops.size() == 1) {
                Point destination = stops.getFirst();
                clearRoute();
                return destination;
            }
            stops.removeFirst();
            fogLegs.removeFirst();
            routeNeedsRecalculation = true;
        }
        return null;
    }

    private void updateRouteAfterWorldChange(boolean worldChanged) {
        if (stops.isEmpty()) {
            return;
        }
        if (routeEndpointsInsideSnapshot()) {
            boolean moved = distance(player, routeOrigin) >= ROUTE_RECALC_DISTANCE;
            if (worldChanged || moved || routeNeedsRecalculation) {
                recomputeActiveRoute(!worldChanged && !routeNeedsRecalculation);
            }
            return;
        }
        routeNeedsRecalculation = true;
        if (worldChanged && !routeWithinKnownSnapshot()) {
            activeRoute.clear();
            resetRouteCaches();
        }
    }

    private boolean routeEndpointsInsideSnapshot() {
        if (!worldFog.contains(player)) {
            return false;
        }
        for (Point stop : stops) {
            if (!worldFog.contains(stop)) {
                return false;
            }
        }
        return true;
    }

    private void recomputeActiveRoute(boolean onlyPlayerMoved) {
        List<Point> found = computeOrderedRoute(onlyPlayerMoved);
        if (found.isEmpty()) {
            // A smaller map window can contain both endpoints but omit the road between them.
            if (activeRoute.stream().anyMatch(point -> !worldFog.contains(point))
                    && routeWithinKnownSnapshot()) {
                routeOrigin = player;
                routeNeedsRecalculation = false;
                return;
            }
            clearRoute();
            return;
        }
        activeRoute.clear();
        activeRoute.addAll(found);
        resetRouteCaches();
        routeOrigin = player;
        routeNeedsRecalculation = false;
    }

    private List<Point> computeOrderedRoute(boolean onlyPlayerMoved) {
        List<Point> combined = new ArrayList<>();
        Point current = player;
        for (int i = 0; i < stops.size(); i++) {
            Point target = stops.get(i);
            List<Point> leg = computeRoute(current, target, fogLegs.get(i));
            if (leg.isEmpty()) {
                return List.of();
            }
            appendDistinct(combined, leg);
            if (onlyPlayerMoved && i == 0 && stops.size() > 1) {
                // All remaining legs have the same endpoints, roads and exploration data.
                int firstStop = activeRoute.indexOf(target);
                if (firstStop >= 0) {
                    appendDistinct(combined, activeRoute.subList(firstStop + 1, activeRoute.size()));
                    break;
                }
            }
            current = target;
        }
        return combined;
    }

    private static void appendDistinct(List<Point> destination, List<Point> source) {
        for (Point point : source) {
            if (destination.isEmpty() || !destination.get(destination.size() - 1).equals(point)) {
                destination.add(point);
            }
        }
    }

    private void resetRouteMatchCache() {
        cachedRouteMatch = null;
        routeMatchCached = false;
    }

    private void resetRouteCaches() {
        cachedRouteSnapshot = null;
        routeDistanceCached = false;
        cachedRouteDistance = 0.0;
        resetRouteMatchCache();
    }

    private RouteMatch routeMatch() {
        if (!routeMatchCached) {
            cachedRouteMatch = locateOnRoute();
            routeMatchCached = true;
        }
        return cachedRouteMatch;
    }

    private RouteMatch locateOnRoute() {
        if (activeRoute.isEmpty()) {
            return null;
        }
        if (activeRoute.size() == 1) {
            return new RouteMatch(0, 0.0, activeRoute.get(0), 0.0);
        }
        int bestSegment = 1;
        double bestParameter = 0.0;
        Point bestPoint = activeRoute.get(0);
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        for (int index = 1; index < activeRoute.size(); index++) {
            Point a = activeRoute.get(index - 1);
            Point b = activeRoute.get(index);
            double dx = b.x() - a.x();
            double dy = b.y() - a.y();
            double lengthSquared = dx * dx + dy * dy;
            double parameter = 0.0;
            if (lengthSquared > 0.0) {
                parameter = ((player.x() - a.x()) * dx + (player.y() - a.y()) * dy) / lengthSquared;
                parameter = Math.max(0.0, Math.min(1.0, parameter));
            }
            double px = a.x() + dx * parameter;
            double py = a.y() + dy * parameter;
            double distX = px - player.x();
            double distY = py - player.y();
            double distSquared = distX * distX + distY * distY;
            if (distSquared < bestDistanceSquared) {
                bestDistanceSquared = distSquared;
                bestSegment = index;
                bestParameter = parameter;
                bestPoint = new Point(px, py);
            }
        }
        double remaining = distance(bestPoint, activeRoute.get(bestSegment));
        for (int index = bestSegment + 1; index < activeRoute.size(); index++) {
            remaining += distance(activeRoute.get(index - 1), activeRoute.get(index));
        }
        return new RouteMatch(bestSegment, bestParameter, bestPoint, remaining);
    }

    private boolean routeWithinKnownSnapshot() {
        if (routeThroughFog()) {
            return true;
        }
        for (Point point : activeRoute) {
            if (worldFog.contains(point) && !worldFog.known(point)) {
                return false;
            }
        }
        for (int index = 1; index < activeRoute.size(); index++) {
            if (!segmentKnown(activeRoute.get(index - 1), activeRoute.get(index), worldFog, true)) {
                return false;
            }
        }
        return true;
    }

    private static List<Road> sliceVisibleRoads(List<Road> roads, WorldFog fog) {
        List<Road> visible = new ArrayList<>();
        for (Road road : roads) {
            List<Point> points = road.points();
            List<Point> current = new ArrayList<>();
            for (int index = 1; index < points.size(); index++) {
                Point from = points.get(index - 1);
                Point to = points.get(index);
                if (segmentKnown(from, to, fog)) {
                    if (current.isEmpty()) {
                        current.add(from);
                    }
                    current.add(to);
                } else if (!current.isEmpty()) {
                    visible.add(new Road(road.name(), road.major(), List.copyOf(current)));
                    current.clear();
                }
            }
            if (!current.isEmpty()) {
                visible.add(new Road(road.name(), road.major(), List.copyOf(current)));
            }
        }
        return List.copyOf(visible);
    }

    private static boolean segmentKnown(Point from, Point to, WorldFog fog) {
        return segmentKnown(from, to, fog, false);
    }

    private static boolean segmentKnown(Point from, Point to, WorldFog fog, boolean allowOutside) {
        if (!pointAllowed(from, fog, allowOutside) || !pointAllowed(to, fog, allowOutside)) {
            return false;
        }
        double startX = from.x();
        double startY = from.y();
        double deltaX = to.x() - startX;
        double deltaY = to.y() - startY;
        int startBlockX = blockIndex(startX);
        int startBlockY = blockIndex(startY);
        int endBlockX = blockIndex(to.x());
        int endBlockY = blockIndex(to.y());
        if (!blockAllowed(startBlockX, startBlockY, fog, allowOutside)) {
            return false;
        }
        if (startBlockX == endBlockX && startBlockY == endBlockY) {
            return true;
        }
        int stepX = Integer.compare(endBlockX, startBlockX);
        int stepY = Integer.compare(endBlockY, startBlockY);
        double deltaTMaxX = stepX == 0 ? Double.POSITIVE_INFINITY : BLOCK_SIZE / Math.abs(deltaX);
        double deltaTMaxY = stepY == 0 ? Double.POSITIVE_INFINITY : BLOCK_SIZE / Math.abs(deltaY);
        double nextTMaxX = stepX == 0 ? Double.POSITIVE_INFINITY : nextBoundaryT(startX, deltaX, startBlockX, stepX);
        double nextTMaxY = stepY == 0 ? Double.POSITIVE_INFINITY : nextBoundaryT(startY, deltaY, startBlockY, stepY);
        int blockX = startBlockX;
        int blockY = startBlockY;
        while (blockX != endBlockX || blockY != endBlockY) {
            boolean advanceX;
            boolean advanceY;
            if (blockX == endBlockX) {
                advanceX = false;
                advanceY = true;
            } else if (blockY == endBlockY) {
                advanceX = true;
                advanceY = false;
            } else if (nextTMaxX < nextTMaxY - AXIS_TIE_EPSILON) {
                advanceX = true;
                advanceY = false;
            } else if (nextTMaxY < nextTMaxX - AXIS_TIE_EPSILON) {
                advanceX = false;
                advanceY = true;
            } else {
                advanceX = true;
                advanceY = true;
            }
            if (advanceX) {
                blockX += stepX;
                nextTMaxX += deltaTMaxX;
            }
            if (advanceY) {
                blockY += stepY;
                nextTMaxY += deltaTMaxY;
            }
            if (!blockAllowed(blockX, blockY, fog, allowOutside)) {
                return false;
            }
        }
        return true;
    }

    private static int blockIndex(double coordinate) {
        return (int) Math.floor(coordinate / BLOCK_SIZE);
    }

    private static double nextBoundaryT(double origin, double delta, int block, int step) {
        double boundary = (step > 0 ? block + 1 : block) * BLOCK_SIZE;
        return (boundary - origin) / delta;
    }

    private static boolean pointAllowed(Point point, WorldFog fog, boolean allowOutside) {
        return allowOutside ? !fog.contains(point) || fog.known(point) : fog.known(point);
    }

    private static boolean blockAllowed(int blockX, int blockY, WorldFog fog, boolean allowOutside) {
        double centerX = (blockX + 0.5) * BLOCK_SIZE;
        double centerY = (blockY + 0.5) * BLOCK_SIZE;
        Point center = new Point(centerX, centerY);
        if (allowOutside && !fog.contains(center)) {
            return true;
        }
        return fog.known(center);
    }

    private static double distance(Point first, Point second) {
        return Math.hypot(first.x() - second.x(), first.y() - second.y());
    }

    String pinLabel(Pin pin) {
        if (labels != null && isAutomatic(pin.category())) {
            return labels.apply(pin.category() == Category.DEATH ? "pin.deathLabel" : "pin.parkingLabel");
        }
        return pin.name() == null ? "" : pin.name();
    }

    private String nextPinName() {
        int index = 1;
        String prefix = (labels == null ? "Pin" : labels.apply("pin.defaultName")) + " ";
        while (pinNameExists(prefix + index)) {
            index++;
        }
        return prefix + index;
    }

    private boolean pinNameExists(String name) {
        for (Pin pin : pins) {
            if (name.equals(pin.name())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsPoint(List<Point> polygon, Point point) {
        if (polygon == null || polygon.size() < 3) {
            return false;
        }
        boolean inside = false;
        int previous = polygon.size() - 1;
        for (int current = 0; current < polygon.size(); current++) {
            Point a = polygon.get(current);
            Point b = polygon.get(previous);
            if ((a.y() > point.y()) != (b.y() > point.y())) {
                double intersectionX = (b.x() - a.x()) * (point.y() - a.y()) / (b.y() - a.y()) + a.x();
                if (point.x() < intersectionX) {
                    inside = !inside;
                }
            }
            previous = current;
        }
        return inside;
    }

    private static String[] coordinateParts(String query) {
        Matcher labeled = MAP_COORDINATES.matcher(query);
        if (labeled.matches()) {
            return new String[] {labeled.group(1), labeled.group(2)};
        }
        String[] parts;
        if (query.indexOf(',') >= 0) {
            parts = query.split(",", -1);
        } else {
            parts = query.split("\\s+");
        }
        if (parts.length != 2) {
            return null;
        }
        String x = parts[0].trim();
        String y = parts[1].trim();
        if (x.isEmpty() || y.isEmpty()) {
            return null;
        }
        return new String[] {x, y};
    }

    private Point findByName(String query) {
        for (Place place : scene.places()) {
            if (place.name() != null && place.name().equalsIgnoreCase(query) && isKnownPoint(place.point())) {
                return place.point();
            }
        }
        for (Pin pin : pins) {
            if (pinLabel(pin).equalsIgnoreCase(query) || query.equalsIgnoreCase(pin.name())) {
                return pin.point();
            }
        }
        List<Road> roads = roadsForSearch();
        for (Road road : roads) {
            if (road.name() != null && road.name().equalsIgnoreCase(query)) {
                Point middle = roadMiddle(road);
                if (isKnownPoint(middle)) {
                    return middle;
                }
            }
        }
        for (MapNote note : context.notes()) {
            if (note != null && note.name() != null && note.name().equalsIgnoreCase(query)
                    && isKnownPoint(note.point())) {
                return note.point();
            }
        }
        String lower = query.toLowerCase(Locale.ROOT);
        for (Place place : scene.places()) {
            if (containsIgnoreCase(place.name(), lower) && isKnownPoint(place.point())) {
                return place.point();
            }
        }
        for (Pin pin : pins) {
            if (containsIgnoreCase(pinLabel(pin), lower) || containsIgnoreCase(pin.name(), lower)) {
                return pin.point();
            }
        }
        for (Road road : roads) {
            if (containsIgnoreCase(road.name(), lower)) {
                Point middle = roadMiddle(road);
                if (isKnownPoint(middle)) {
                    return middle;
                }
            }
        }
        for (MapNote note : context.notes()) {
            if (note != null && containsIgnoreCase(note.name(), lower) && isKnownPoint(note.point())) {
                return note.point();
            }
        }
        return null;
    }

    private boolean isKnownPoint(Point point) {
        return point != null && known(point);
    }

    private static boolean containsIgnoreCase(String name, String lowerQuery) {
        return name != null && name.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private static Point roadMiddle(Road road) {
        List<Point> points = road.points();
        if (points == null || points.isEmpty()) {
            return null;
        }
        return points.get(points.size() / 2);
    }
}
