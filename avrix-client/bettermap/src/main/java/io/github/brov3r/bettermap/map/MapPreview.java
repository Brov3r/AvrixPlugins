package io.github.brov3r.bettermap.map;

import static io.github.brov3r.bettermap.map.MapLocale.tr;

import com.avrix.api.ui.AvrixUi;
import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.render.RenderManager;
import com.lixui.text.Font;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.Widget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

/**
 * Leaf map widget that renders the full-screen map or minimap preview and handles map interaction.
 */
public final class MapPreview extends Widget {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapPreview.class);
    private static final int MAX_INPUT_CODE_POINTS = 50;
    private static final float MINI_HANDLE_SIZE = 24f;
    private static final float MINI_MIN_GESTURE_SIZE = 96f;
    private static final double DRAW_MIN_DISTANCE_PIXELS = 3.0;
    private static final double SCROLL_ZOOM_BASE = 1.15;
    private static final double DOUBLE_CLICK_ZOOM_FACTOR = 1.5;
    private static final double DRAG_ROTATE_RADIANS_PER_PIXEL = 0.01;
    private static final double KEY_ROTATE_RADIANS = Math.PI / 12.0;
    private static final double MIN_CAMERA_SCALE = 0.015625;
    private static final double MAX_CAMERA_SCALE = 16.0;
    private static final double EARTH_CIRCUMFERENCE_METERS = 40075016.68557849;

    private final WorldMaps owner;
    private MapScene scene;
    private final MapSession session;
    private MapPainter painter;
    private final MapArt art = new MapArt();
    private final MapChrome chrome;
    private final MiniLayout miniLayout;
    private final MapPan pan = new MapPan();

    private MapScene.Point guide;
    private WorldProfile profile;
    private MapProfile previousProfile;
    private MapProfile previousExternal;
    private boolean strokeActive;
    private MapScene.Point pendingStrokeStart;
    private float pendingStrokeX;
    private float pendingStrokeY;
    private final EnumSet<MouseButton> downButtons = EnumSet.noneOf(MouseButton.class);
    private final EnumSet<MouseButton> suppressedButtons = EnumSet.noneOf(MouseButton.class);

    private Mode mode;
    private boolean liveFailed;
    private boolean editing;
    private boolean naming;
    private boolean searchMiss;
    private StringBuilder input;
    private MapScene.Point pendingPinPoint;
    private MapScene.Point target;
    private MapScene.Point cursor;
    private MapScene.Point localPlayerPoint;
    private MapScene.Person motion;
    private double localHeading;
    private double localSpeedKph;
    private String message = "";
    private boolean fullLogged;
    private boolean miniLogged;
    private double lastViewportX = Double.NaN;
    private double lastViewportY = Double.NaN;
    private double lastViewportSpan = Double.NaN;
    private Mode lastViewportMode;

    private boolean hasPointer;
    private float lastPointerX;
    private float lastPointerY;
    private boolean pressOnChrome;
    private float lastDragX;
    private float lastDragY;

    private boolean miniDragging;
    private MiniHandle activeMiniHandle = MiniHandle.NONE;
    private float miniHandleX;
    private float miniHandleY;
    private float miniHandleSize;
    private float miniHandleOffsetX;
    private float miniHandleOffsetY;

    private enum MiniHandle {
        /** No minimap handle is active. */
        NONE,
        /** Top-left minimap move handle is active. */
        MOVE,
        /** Bottom-right minimap resize handle is active. */
        RESIZE
    }

    /**
     * Display modes of the map preview.
     */
    enum Mode {
        /** Map surface is hidden and only chrome is displayed and hit-tested. */
        CLOSED,
        /** Full-screen map mode. */
        FULL,
        /** Top-right minimap mode. */
        MINI
    }

    /**
     * Creates the map preview in the requested initial mode and seeds a route to the first place.
     *
     * @param autoOpen true to start in full-screen mode, false to start with only chrome visible
     */
    public MapPreview(boolean autoOpen) {
        this.owner = null;
        this.scene = PreviewScene.create();
        this.session = new MapSession(scene, new PreviewDiscovery(), MapLocale::tr);
        this.painter = new MapPainter(scene, art);
        this.chrome = new MapChrome(art);
        this.miniLayout = new MiniLayout(true);
        this.mode = autoOpen ? Mode.FULL : Mode.CLOSED;
        this.cursor = session.player();
        this.localPlayerPoint = cursor;
        updateLocalPerson(scene.people());

        initializeWidget(autoOpen);

        if (!scene.places().isEmpty()) {
            session.navigate(scene.places().get(0).point());
        }
        session.updateContext(MapContext.preview(scene.people()));
        seedPreviewJournal();
    }

    /**
     * Creates a live world map widget from game world data without preview test content or a seeded route.
     *
     * @param owner world map controller that receives render-thread UI signals
     * @param scene initial world map scene
     * @param fog initial fog data for the world map
     * @param people initial world people list with the local player first
     */
    MapPreview(WorldMaps owner, MapScene scene, WorldFog fog, List<MapScene.Person> people) {
        this.owner = owner;
        this.scene = scene;
        this.session = new MapSession(sessionSeedScene(scene, people), null, MapLocale::tr);
        this.painter = new MapPainter(scene, art);
        this.chrome = new MapChrome(art);
        this.miniLayout = new MiniLayout(false);
        this.mode = Mode.CLOSED;
        this.cursor = people.getFirst().point();
        this.localPlayerPoint = cursor;
        initializeWidget(false);
        updateWorld(scene, fog, people);
    }

    /**
     * Releases the icon and marker textures owned by this widget before its UI context is detached.
     */
    @Override
    protected void onDetached() {
        art.release();
    }

    private void initializeWidget(boolean focusable) {
        setFillViewport(true);
        setFocusable(focusable);
        setFocusOutlineEnabled(false);
        setClipToBounds(true);
    }

    /**
     * Returns the current display mode.
     *
     * @return current display mode
     */
    Mode mode() {
        return mode;
    }

    /**
     * Reports whether this widget is the standalone demo preview without a live world owner.
     *
     * @return true only when no world owner is attached
     */
    boolean preview() {
        return owner == null;
    }

    /**
     * Replaces the rendered world scene, fog and people, rebuilding the painter only when the scene instance changes.
     *
     * @param scene current world map scene
     * @param fog current fog data
     * @param people current world people list with the local player first
     */
    void updateWorld(MapScene scene, WorldFog fog, List<MapScene.Person> people) {
        if (this.scene != scene) {
            this.scene = scene;
            this.painter = new MapPainter(scene, art);
        }
        if (motion == null || preview() || owner.tracked() == null) {
            updateLocalPerson(people);
            motion = null;
        }
        boolean followPlayer = miniLayout.state().follow() && !miniDragging;
        boolean guidingToStop = guide != null && session.stops().contains(guide);
        MapScene.Point arrived = session.updateWorld(scene, fog, people.getFirst().point(), followPlayer);
        if (guidingToStop && !session.stops().contains(guide)) {
            guide = null;
        }
        if (arrived != null && arrived.equals(target)) {
            select(null);
        }
        session.journal().sample(session.player());
        painter.updatePeople(people);
        applyMini();
        refreshCursor();
        reportViewportIfChanged();
        syncProfile();
    }

    /**
     * Returns the minimap layout model used by the minimap controls.
     *
     * @return minimap layout model
     */
    MiniLayout layoutMini() {
        return miniLayout;
    }

    boolean miniAllowed() {
        return owner == null || owner.miniAllowed();
    }

    boolean fullAllowed() {
        return owner == null || owner.fullAllowed();
    }

    /**
     * Applies a manual zoom multiplier to the minimap camera and disables minimap auto-zoom.
     *
     * @param factor positive zoom multiplier
     */
    void zoomMini(double factor) {
        if (!Double.isFinite(factor) || factor <= 0.0) {
            return;
        }
        MapCamera camera = session.camera(true);
        double scale = camera.scale() * factor;
        if (!Double.isFinite(scale) || scale <= 0.0) {
            return;
        }
        double clamped = Math.max(MIN_CAMERA_SCALE, Math.min(MAX_CAMERA_SCALE, scale));
        miniLayout.manualZoom(clamped);
        applyMini();
        refreshCursor();
        reportViewportIfChanged();
    }

    /**
     * Applies the current minimap layout state to the minimap camera using the latest local player data.
     */
    void applyMini() {
        MapCamera camera = session.camera(true);
        MapScene.Point player = localPlayerPoint != null ? localPlayerPoint : session.player();
        if (player == null) {
            return;
        }
        miniLayout.apply(camera, player, localHeading, localSpeedKph, miniDragging);
    }

    /**
     * Appends a route stop at the supplied world point and reports the result.
     *
     * @param point world point for the new route stop
     */
    void appendStop(MapScene.Point point) {
        boolean appended = session.appendStop(point);
        if (appended) {
            select(point);
            message = tr("notice.stop");
            guide = null;
        } else {
            message = tr("notice.stopFailed");
        }
    }

    /**
     * Stores or clears the manual HUD guide target.
     *
     * @param point world target to guide toward, or null to clear it
     */
    void guide(MapScene.Point point) {
        guide = point;
    }

    void clearRoute() {
        guide = null;
        session.clearRoute();
    }

    /**
     * Binds the world profile store used to restore and persist live map state.
     *
     * @param profile world profile store, or null to disable profile persistence
     */
    void bindProfile(WorldProfile profile) {
        this.profile = profile;
        if (profile == null) {
            previousProfile = null;
            previousExternal = null;
            return;
        }
        MapProfile initial = profile.current();
        if (initial == null) {
            previousProfile = null;
            previousExternal = null;
            return;
        }
        session.restore(initial);
        miniLayout.restore(initial.layout());
        applyMini();
        previousProfile = session.profile(miniLayout.state());
        previousExternal = initial;
    }

    /**
     * Updates the immutable map context used by map overlays.
     *
     * @param value latest map context
     */
    void updateContext(MapContext value) {
        session.updateContext(value);
    }

    /**
     * Sets the status message displayed by the chrome.
     *
     * @param text status text, or null to clear the message
     */
    void feedback(String text) {
        message = text == null ? "" : text;
    }

    /**
     * Performs a context action in live full-screen mode or simulates it locally in preview.
     *
     * @param action context action request
     */
    void action(MapContext.Request action) {
        if (mode != Mode.FULL || action == null) {
            return;
        }
        if (!preview()) {
            owner.action(action);
            return;
        }
        session.simulate(action);
        feedback(previewActionMessage(action.action()));
    }

    /**
     * Requests the display mode in live mode or applies it directly in the standalone preview.
     *
     * @param newMode requested display mode, or null to close the map
     */
    void show(Mode newMode) {
        Mode next = newMode == null ? Mode.CLOSED : newMode;
        if (!preview()) {
            owner.request(next);
            return;
        }
        applyMode(next);
    }

    /**
     * Applies a controller-selected display mode directly on the render thread and applies live camera parameters.
     *
     * @param newMode display mode to apply, or null to close the map
     * @param x optional world center X coordinate for live full-screen display
     * @param y optional world center Y coordinate for live full-screen display
     * @param zoom optional native zoom level for live full-screen display
     */
    void display(Mode newMode, Double x, Double y, Double zoom) {
        Mode next = newMode == null ? Mode.CLOSED : newMode;
        applyMode(next);
        if (preview()) {
            return;
        }
        if (next == Mode.FULL) {
            finishPan();
            MapCamera camera = session.camera(false);
            if (x == null || y == null) {
                MapScene.Point player = session.player();
                if (player != null) {
                    camera.center(player.x(), player.y());
                }
            } else if (Double.isFinite(x) && Double.isFinite(y)) {
                camera.center(x, y);
            }
            if (zoom != null && Double.isFinite(zoom)) {
                double scale = Math.pow(2.0, zoom)
                        * Math.max(1.0, bounds().height()) / EARTH_CIRCUMFERENCE_METERS;
                if (!Double.isNaN(scale)) {
                    double clamped = Math.max(MIN_CAMERA_SCALE, Math.min(MAX_CAMERA_SCALE, scale));
                    camera.setScale(clamped);
                }
            }
            refreshCursor();
        }
        if (next != Mode.CLOSED) {
            resetViewportReport();
            reportViewportIfChanged();
        }
    }

    private void applyMode(Mode next) {
        if (next != mode) {
            endStroke();
            pan.reset();
            suppressedButtons.addAll(downButtons);
            downButtons.clear();
            chrome.dismiss();
            chrome.closePanel(this);
            chrome.invalidateHits();
            activeMiniHandle = MiniHandle.NONE;
            miniDragging = false;
        }
        if (!preview() && next != mode) {
            resetViewportReport();
        }
        mode = next;
        if (next == Mode.FULL) {
            setFocusable(true);
            if (context() != null) {
                context().requestFocus(this);
            }
        } else {
            cancelEditing();
            pressOnChrome = false;
            releaseFocusIfOwned();
            setFocusable(false);
        }
        if (next != Mode.CLOSED) {
            applyMini();
            refreshCursor();
        }
    }

    /**
     * Returns the map session backing this preview.
     *
     * @return map session
     */
    MapSession session() {
        return session;
    }

    /**
     * Returns the active map rectangle in fullscreen-root coordinates.
     *
     * @return active map bounds, or an empty rectangle when closed
     */
    Rect mapBounds() {
        if (mode == Mode.CLOSED) {
            return Rect.EMPTY;
        }
        float width = bounds().width();
        float height = bounds().height();
        if (width <= 0f || height <= 0f) {
            return Rect.EMPTY;
        }
        if (mode == Mode.FULL) {
            return new Rect(0f, 0f, width, height);
        }
        if (mode == Mode.MINI) {
            var box = miniLayout.bounds(width, height);
            float x = (float) box.x();
            float y = (float) box.y();
            float size = (float) box.size();
            if (!Float.isFinite(x) || !Float.isFinite(y)
                    || !Float.isFinite(size) || size <= 0f) {
                return Rect.EMPTY;
            }
            return new Rect(x, y, size, size);
        }
        return Rect.EMPTY;
    }

    /**
     * Reports whether the map surface is clipped to a circular mask.
     *
     * @return true when circular masking is enabled
     */
    boolean round() {
        return miniLayout.state().round();
    }

    /**
     * Toggles circular masking of the map surface.
     */
    void toggleRound() {
        miniLayout.toggleRound();
    }

    /**
     * Returns the top-left minimap move handle bounds in fullscreen-root coordinates.
     *
     * @return 24x24 move handle rectangle, or an empty rectangle outside minimap mode
     */
    Rect miniMoveHandle() {
        Rect map = mapBounds();
        if (mode != Mode.MINI || map.isEmpty()) {
            return Rect.EMPTY;
        }
        return new Rect(map.x(), map.y(), MINI_HANDLE_SIZE, MINI_HANDLE_SIZE);
    }

    /**
     * Returns the bottom-right minimap resize handle bounds in fullscreen-root coordinates.
     *
     * @return 24x24 resize handle rectangle, or an empty rectangle outside minimap mode
     */
    Rect miniResizeHandle() {
        Rect map = mapBounds();
        if (mode != Mode.MINI || map.isEmpty()) {
            return Rect.EMPTY;
        }
        return new Rect(map.right() - MINI_HANDLE_SIZE, map.bottom() - MINI_HANDLE_SIZE,
                MINI_HANDLE_SIZE, MINI_HANDLE_SIZE);
    }

    /**
     * Starts editing a search query.
     */
    void beginSearch() {
        finishPan();
        chrome.dismiss();
        searchMiss = false;
        editing = true;
        naming = false;
        input = new StringBuilder();
        pendingPinPoint = null;
    }

    /**
     * Starts editing a pin name at the supplied world point, or adds an auto-named pin in live minimap mode.
     *
     * @param point world location for the new pin, or null to use the current cursor location
     */
    void beginPin(MapScene.Point point) {
        finishPan();
        chrome.dismiss();
        if (!preview() && mode == Mode.MINI) {
            MapScene.Point location = point != null ? point : cursor;
            if (location != null) {
                savePin("", location);
            }
            return;
        }
        editing = true;
        naming = true;
        input = new StringBuilder();
        pendingPinPoint = point != null ? point : cursor;
    }

    /**
     * Returns the active edit text, or null when no edit is in progress.
     *
     * @return current edit text, or null when not editing
     */
    String input() {
        if (!editing || mode == Mode.CLOSED || input == null) {
            return null;
        }
        return input.toString();
    }

    /**
     * Reports whether the current edit is naming a pin.
     *
     * @return true when naming a pin
     */
    boolean naming() {
        return editing && mode != Mode.CLOSED && naming;
    }

    boolean searchMiss() {
        return editing && !naming && searchMiss;
    }

    /**
     * Returns the current status message.
     *
     * @return status message, or an empty string when there is no status
     */
    String message() {
        return message;
    }

    /**
     * Sets the route destination target.
     *
     * @param point world point to use as the navigation target
     */
    void select(MapScene.Point point) {
        target = point;
        message = "";
    }

    /**
     * Returns the current route destination target.
     *
     * @return navigation target, or null when no point is selected
     */
    MapScene.Point target() {
        return target;
    }

    /**
     * Navigates to the current target and reports a failure status when routing fails.
     */
    void navigate() {
        if (target == null) {
            message = tr("notice.select");
            return;
        }
        if (!preview() && (!session.canNavigate(target) || !session.canNavigate(session.player()))) {
            message = tr("route.window");
            return;
        }
        if (!session.navigate(target)) {
            message = tr("notice.noRoute");
            return;
        }
        message = "";
        guide = null;
    }

    /**
     * Returns the world point under the last mouse position.
     *
     * @return world point under the last mouse position
     */
    MapScene.Point worldCursor() {
        return cursor;
    }

    /**
     * Draws the map surface and chrome, isolating live render failures while letting preview failures propagate.
     *
     * @param renderer drawing manager for the current frame
     * @param frame timing information for the current frame
     */
    @Override
    protected void onDraw(RenderManager renderer, FrameInfo frame) {
        if (preview()) {
            drawFrame(renderer, frame);
            reportViewportIfChanged();
            return;
        }
        if (liveFailed) {
            return;
        }
        try {
            drawFrame(renderer, frame);
            reportViewportIfChanged();
        } catch (RuntimeException exception) {
            liveFailed = true;
            LOGGER.error("BetterMap live map rendering failed", exception);
            cancelEditing();
            releaseFocusIfOwned();
            setFocusable(false);
            setVisible(false);
            owner.failed();
        }
    }

    private void drawFrame(RenderManager renderer, FrameInfo frame) {
        art.prepare(context());
        if (mode == Mode.FULL) {
            if (pan.hasPending()) {
                pan.advance(session.camera(false), frame.deltaSeconds());
                refreshCursor();
            }
        } else {
            pan.reset();
        }
        if (mode != Mode.CLOSED) {
            MapScene.Person tracked = preview() ? null : owner.tracked();
            if (tracked != null) {
                motion = MiniLayout.smooth(motion, tracked, frame.deltaSeconds());
                localPlayerPoint = motion.point();
                localHeading = motion.heading();
                localSpeedKph = motion.speedKph();
            }
            painter.motion(motion);
            applyMini();
        }
        if (!strokeActive && activeMiniHandle == MiniHandle.NONE) {
            syncProfile();
        }
        Font font = font();
        HudProjection projection = preview() ? null : owner.projection();
        if (mode != Mode.FULL && (mode == Mode.MINI || !preview())
                && (preview() || projection != null)
                && session.visible(MapSession.Layer.HUD)) {
            MapHud.draw(renderer, font, localBounds(), session, art, projection, guide, preview());
        }
        if (mode == Mode.FULL) {
            Rect map = mapBounds();
            drawMap(renderer, font, map, false);
            chrome.draw(renderer, font, this);
            if (!fullLogged) {
                fullLogged = true;
                if (preview()) {
                    LOGGER.info("BetterMap full preview rendered: screen={}x{}, map={}x{}, places={}, routeVertices={}",
                            bounds().width(), bounds().height(), map.width(), map.height(),
                            scene.places().size(), session.route().size());
                } else {
                    LOGGER.info("BetterMap full world rendered: screen={}x{}, map={}x{}, places={}, routeVertices={}",
                            bounds().width(), bounds().height(), map.width(), map.height(),
                            scene.places().size(), session.route().size());
                }
            }
        } else if (mode == Mode.MINI) {
            Rect map = mapBounds();
            drawMap(renderer, font, map, true);
            chrome.draw(renderer, font, this);
            if (!miniLogged) {
                miniLogged = true;
                if (preview()) {
                    LOGGER.info("BetterMap mini preview rendered: screen={}x{}, map={}x{}, places={}, routeVertices={}",
                            bounds().width(), bounds().height(), map.width(), map.height(),
                            scene.places().size(), session.route().size());
                } else {
                    LOGGER.info("BetterMap mini world rendered: screen={}x{}, map={}x{}, places={}, routeVertices={}",
                            bounds().width(), bounds().height(), map.width(), map.height(),
                            scene.places().size(), session.route().size());
                }
            }
        } else if (preview()) {
            chrome.draw(renderer, font, this);
        }
    }

    /**
     * Hit-tests the preview in widget-local coordinates according to the current display mode.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @return this widget when the current mode accepts the point, otherwise null
     */
    @Override
    public Widget hitTest(float x, float y) {
        if (!preview() && mode == Mode.CLOSED) {
            return null;
        }
        if (!contains(x, y)) {
            return null;
        }
        if (mode == Mode.FULL || chrome.popupOpen()) {
            return this;
        }
        if (mode == Mode.MINI) {
            MiniLayout.Box map = miniLayout.bounds(bounds().width(), bounds().height());
            return chrome.acceptsMiniPointer(map, round(), x, y) ? this : null;
        }
        if (mode == Mode.CLOSED) {
            return preview() && chrome.hit(x, y) ? this : null;
        }
        return null;
    }

    /**
     * Records the pointer position and updates the world cursor unless a full-mode pan is pending.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @return true when the pointer move was consumed
     */
    @Override
    protected boolean onPointerMove(float x, float y) {
        recordPointer(x, y);
        if (mode != Mode.FULL || !pan.hasPending()) {
            refreshCursor();
        }
        return true;
    }

    /**
     * Clears the hover highlight when the pointer leaves the map widget.
     */
    @Override
    protected void onPointerExit() {
        chrome.hover(Float.NaN, Float.NaN);
        if (mode == Mode.MINI && !chrome.popupOpen()) {
            chrome.invalidateHits();
        }
    }

    /**
     * Records the press, tracks valid buttons, defers freehand start, selects a minimap handle when allowed,
     * releases focus outside full mode, and consumes the press.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button pressed mouse button
     * @param modifiers active keyboard modifiers
     * @return true when the press was consumed
     */
    @Override
    protected boolean onPointerPress(float x, float y, MouseButton button, Modifiers modifiers) {
        finishPan();
        if (button == MouseButton.LEFT) {
            endStroke();
            pan.reset();
        }
        downButtons.add(button);
        suppressedButtons.remove(button);
        activeMiniHandle = MiniHandle.NONE;
        updateCursor(x, y);
        pressOnChrome = chrome.hit(x, y);
        boolean popup = chrome.popupOpen();
        lastDragX = x;
        lastDragY = y;
        if (mode == Mode.MINI && button == MouseButton.LEFT && !pressOnChrome && !popup) {
            Rect map = mapBounds();
            if (!map.isEmpty()) {
                if (miniMoveHandle().contains(x, y)) {
                    activeMiniHandle = MiniHandle.MOVE;
                    miniHandleX = map.x();
                    miniHandleY = map.y();
                    miniHandleSize = map.width();
                    miniHandleOffsetX = x - map.x();
                    miniHandleOffsetY = y - map.y();
                } else if (miniResizeHandle().contains(x, y)) {
                    activeMiniHandle = MiniHandle.RESIZE;
                    miniHandleX = map.x();
                    miniHandleY = map.y();
                    miniHandleSize = map.width();
                    miniHandleOffsetX = x - map.right();
                    miniHandleOffsetY = y - map.bottom();
                }
            }
        }
        if (mode == Mode.FULL && button == MouseButton.LEFT && !pressOnChrome && !editing && !popup) {
            MapJournal journal = session.journal();
            if (journal.tool() == MapJournal.Tool.DRAW) {
                MapScene.Point point = worldAt(x, y);
                if (point != null) {
                    pendingStrokeStart = point;
                    pendingStrokeX = x;
                    pendingStrokeY = y;
                }
            }
        }
        if (mode != Mode.FULL) {
            releaseFocusIfOwned();
        }
        return true;
    }

    /**
     * Absorbs stale releases after a mode change or finishes active freehand strokes and pending presses.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button released mouse button
     * @param modifiers active keyboard modifiers
     * @return true when the release was consumed
     */
    @Override
    protected boolean onPointerRelease(float x, float y, MouseButton button, Modifiers modifiers) {
        finishPan();
        if (suppressAfterPan(button)) {
            downButtons.remove(button);
            return true;
        }
        downButtons.remove(button);
        if (button == MouseButton.LEFT && (strokeActive || pendingStrokeStart != null)) {
            // A stroke released over a toolbar button must not trigger its action.
            suppressedButtons.add(button);
            endStroke();
            saveProfile();
            updateCursor(x, y);
            return true;
        }
        return false;
    }

    /**
     * Clears captured button and handle state, discards pending strokes without journal changes,
     * and reapplies mini follow.
     *
     * @param button mouse button whose pointer capture was cancelled
     */
    @Override
    protected void onPointerCaptureCancelled(MouseButton button) {
        endStroke();
        pan.reset();
        downButtons.remove(button);
        suppressedButtons.remove(button);
        pressOnChrome = false;
        activeMiniHandle = MiniHandle.NONE;
        miniDragging = false;
        if (mode == Mode.MINI) {
            applyMini();
            refreshCursor();
            reportViewportIfChanged();
        }
    }

    /**
     * Absorbs stale drags, blocks drags while a popup is open, and pauses minimap centering when appropriate.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button dragged mouse button
     * @param modifiers modifiers captured at press time
     * @return true when the drag start was handled
     */
    @Override
    protected boolean onDragStart(float x, float y, MouseButton button, Modifiers modifiers) {
        if (suppressedButtons.contains(button)) {
            return true;
        }
        if (button == MouseButton.RIGHT) {
            finishPan();
        }
        if (mode == Mode.MINI && !pressOnChrome && !chrome.popupOpen()
                && (button == MouseButton.LEFT || button == MouseButton.RIGHT)) {
            miniDragging = true;
            return true;
        }
        return mode == Mode.FULL && !pressOnChrome && !chrome.popupOpen() && !editing
                && (button == MouseButton.LEFT || button == MouseButton.RIGHT);
    }

    /**
     * Handles deferred freehand strokes, minimap resize or move, panning, and rotation while filtering stale input.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button dragged mouse button
     * @param modifiers modifiers captured at press time
     * @return true when the drag was handled or absorbed
     */
    @Override
    protected boolean onDrag(float x, float y, MouseButton button, Modifiers modifiers) {
        if (suppressedButtons.contains(button)) {
            return true;
        }
        if (pressOnChrome || mode == Mode.CLOSED) {
            return false;
        }
        if (chrome.popupOpen()) {
            return true;
        }
        double dx = x - lastDragX;
        double dy = y - lastDragY;
        lastDragX = x;
        lastDragY = y;
        if (mode == Mode.FULL && button == MouseButton.LEFT
                && (strokeActive || pendingStrokeStart != null)) {
            if (session.journal().tool() != MapJournal.Tool.DRAW || editing) {
                endStroke();
                return true;
            }
            if (pendingStrokeStart != null) {
                float screenDistance = (float) Math.hypot(x - pendingStrokeX, y - pendingStrokeY);
                if (screenDistance < DRAW_MIN_DISTANCE_PIXELS) {
                    return true;
                }
                MapScene.Point point = worldAt(x, y);
                if (point == null) {
                    return true;
                }
                MapJournal journal = session.journal();
                journal.begin(pendingStrokeStart);
                pendingStrokeStart = null;
                strokeActive = true;
                double minDistance = DRAW_MIN_DISTANCE_PIXELS / session.camera(false).scale();
                journal.extend(point, minDistance);
                updateCursor(x, y);
                return true;
            }
            MapScene.Point point = worldAt(x, y);
            if (point != null) {
                double minDistance = DRAW_MIN_DISTANCE_PIXELS / session.camera(false).scale();
                session.journal().extend(point, minDistance);
                updateCursor(x, y);
            }
            return true;
        }
        if (button == MouseButton.LEFT && mode == Mode.MINI && activeMiniHandle != MiniHandle.NONE) {
            miniDragging = true;
            dragMiniHandle(x, y);
            applyMini();
            updateCursor(x, y);
            reportViewportIfChanged();
            return true;
        }
        if (button == MouseButton.LEFT) {
            if (mode == Mode.MINI) {
                miniDragging = true;
                miniLayout.pan(session.camera(true), dx, dy);
                applyMini();
                updateCursor(x, y);
                reportViewportIfChanged();
            } else {
                pan.add(dx, dy);
                if (!pan.hasPending()) {
                    refreshCursor();
                }
            }
            return true;
        }
        if (button == MouseButton.RIGHT) {
            finishPan();
            if (mode == Mode.MINI) {
                miniDragging = true;
                double angle = normalizeAngle(session.camera(true).angle()
                        + dx * DRAG_ROTATE_RADIANS_PER_PIXEL);
                miniLayout.manualRotation(angle);
                applyMini();
            } else {
                session.camera(false).rotateAt(0.0, 0.0,
                        dx * DRAG_ROTATE_RADIANS_PER_PIXEL);
            }
            updateCursor(x, y);
            reportViewportIfChanged();
            return true;
        }
        return false;
    }

    /**
     * Absorbs stale drag ends or ends a drag gesture and reapplies minimap follow or manual placement.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button released mouse button
     * @param modifiers modifiers captured at press time
     * @return true when the drag end was handled or absorbed
     */
    @Override
    protected boolean onDragEnd(float x, float y, MouseButton button, Modifiers modifiers) {
        if (suppressAfterPan(button)) {
            return true;
        }
        if (mode == Mode.MINI && activeMiniHandle != MiniHandle.NONE) {
            dragMiniHandle(x, y);
            saveProfile();
        }
        activeMiniHandle = MiniHandle.NONE;
        if (mode == Mode.MINI) {
            miniDragging = false;
            applyMini();
            refreshCursor();
            reportViewportIfChanged();
            return true;
        }
        miniDragging = false;
        return false;
    }

    private boolean suppressAfterPan(MouseButton button) {
        if (button == MouseButton.LEFT && pan.dragged()) {
            suppressedButtons.add(button);
        }
        return suppressedButtons.contains(button);
    }

    /**
     * Zooms the camera at the pointer position and always consumes the scroll event.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param deltaX horizontal scroll amount in wheel steps
     * @param deltaY vertical scroll amount in wheel steps
     * @return always true
     */
    @Override
    protected boolean onPointerScroll(float x, float y, float deltaX, float deltaY) {
        finishPan();
        updateCursor(x, y);
        if (mode != Mode.CLOSED && !editing && !chrome.popupOpen() && !chrome.hit(x, y) && deltaY != 0f) {
            double factor = Math.pow(SCROLL_ZOOM_BASE, deltaY);
            if (Double.isFinite(factor) && factor > 0.0) {
                zoomAt(x, y, factor);
            }
        }
        return true;
    }

    /**
     * Absorbs stale clicks, dispatches chrome clicks first, blocks popup-covered map actions, then runs map tools.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button clicked mouse button
     * @param modifiers active keyboard modifiers
     * @return true when the click was consumed
     */
    @Override
    protected boolean onClick(float x, float y, MouseButton button, Modifiers modifiers) {
        if (suppressedButtons.remove(button)) {
            return true;
        }
        if (mode != Mode.FULL) {
            releaseFocusIfOwned();
        }
        if (button == MouseButton.LEFT && chrome.click(x, y)) {
            activeMiniHandle = MiniHandle.NONE;
            if (previousProfile != session.profile(miniLayout.state())) {
                saveProfile();
            }
            if (mode != Mode.CLOSED) {
                applyMini();
            }
            refreshCursor();
            reportViewportIfChanged();
            return true;
        }
        if (button != MouseButton.LEFT && chrome.hit(x, y)) {
            activeMiniHandle = MiniHandle.NONE;
            chrome.dismiss();
            return true;
        }
        if (mode == Mode.CLOSED) {
            return false;
        }
        if (chrome.dismiss()) {
            return true;
        }
        if (button == MouseButton.RIGHT) {
            MapScene.Point point = worldAt(x, y);
            if (point == null) {
                return false;
            }
            updateCursor(x, y);
            select(point);
            chrome.context(x, y, point);
            return true;
        }
        if (button != MouseButton.LEFT) {
            return false;
        }
        if (mode == Mode.FULL && !editing) {
            MapJournal journal = session.journal();
            MapJournal.Tool tool = journal.tool();
            if (tool == MapJournal.Tool.RULER) {
                MapScene.Point point = worldAt(x, y);
                if (point == null) {
                    return false;
                }
                updateCursor(x, y);
                journal.measure(point);
                return true;
            }
            if (tool == MapJournal.Tool.DRAW) {
                updateCursor(x, y);
                return true;
            }
        }
        if (mode == Mode.MINI) {
            boolean handleClick = activeMiniHandle != MiniHandle.NONE
                    || miniMoveHandle().contains(x, y) || miniResizeHandle().contains(x, y);
            activeMiniHandle = MiniHandle.NONE;
            updateCursor(x, y);
            if (!handleClick && fullAllowed()) {
                show(Mode.FULL);
            }
            return true;
        }
        MapScene.Point point = worldAt(x, y);
        if (point == null) {
            return false;
        }
        updateCursor(x, y);
        select(point);
        return true;
    }

    /**
     * Absorbs stale double clicks and popup-covered clicks, otherwise runs map tools or zooms around the pointer.
     *
     * @param x horizontal pointer coordinate relative to the widget
     * @param y vertical pointer coordinate relative to the widget
     * @param button double-clicked mouse button
     * @param modifiers active keyboard modifiers
     * @return true when the double click was handled or absorbed
     */
    @Override
    protected boolean onDoubleClick(float x, float y, MouseButton button, Modifiers modifiers) {
        if (suppressedButtons.remove(button)) {
            return true;
        }
        if (mode != Mode.FULL) {
            releaseFocusIfOwned();
        }
        if (editing || chrome.popupOpen()) {
            return true;
        }
        if (button == MouseButton.LEFT && chrome.repeatStep(x, y)) {
            refreshCursor();
            reportViewportIfChanged();
            return true;
        }
        if (mode == Mode.CLOSED || button != MouseButton.LEFT || chrome.hit(x, y)) {
            return false;
        }
        if (mode == Mode.MINI && (miniMoveHandle().contains(x, y)
                || miniResizeHandle().contains(x, y))) {
            return false;
        }
        finishPan();
        if (mode == Mode.FULL && !editing) {
            MapJournal journal = session.journal();
            MapJournal.Tool tool = journal.tool();
            if (tool == MapJournal.Tool.RULER) {
                MapScene.Point point = worldAt(x, y);
                if (point != null) {
                    updateCursor(x, y);
                    journal.measure(point);
                }
                return true;
            }
            if (tool == MapJournal.Tool.DRAW) {
                return true;
            }
        }
        updateCursor(x, y);
        zoomAt(x, y, DOUBLE_CLICK_ZOOM_FACTOR);
        return true;
    }

    /**
     * Handles text editing keys and map shortcuts.
     *
     * @param key pressed key
     * @param modifiers active keyboard modifiers
     * @param repeat true for a repeated key press
     * @return true when the key was consumed
     */
    @Override
    protected boolean onKeyPressed(Key key, Modifiers modifiers, boolean repeat) {
        if (editing && mode != Mode.CLOSED && input != null) {
            if (key == Key.BACKSPACE) {
                deleteLastCodePoint();
                searchMiss = false;
                return true;
            }
            if (key == Key.ENTER) {
                commitInput();
                return true;
            }
            if (key == Key.ESCAPE) {
                cancelEditing();
                return true;
            }
            return true;
        }
        if (mode == Mode.CLOSED) {
            return false;
        }
        if (key == Key.ESCAPE && (repeat || chrome.dismiss())) {
            return true;
        }
        MapJournal journal = session.journal();
        if (mode == Mode.FULL && key == Key.ESCAPE
                && journal.tool() != MapJournal.Tool.PAN) {
            finishDrawing();
            return true;
        }
        if (key == Key.Z && modifiers != null && modifiers.control()) {
            journal.undo();
            return true;
        }
        if (!preview() && mode == Mode.FULL) {
            MapBinding binding = owner.binding();
            if (binding != null && binding.matches(key, modifiers)) {
                if (!repeat) {
                    show(Mode.CLOSED);
                }
                return true;
            }
        }
        switch (key) {
            case ESCAPE:
                if (!chrome.closePanel(this)) {
                    show(Mode.CLOSED);
                }
                return true;
            case Q:
                rotateBy(-KEY_ROTATE_RADIANS);
                return true;
            case E:
                rotateBy(KEY_ROTATE_RADIANS);
                return true;
            case C:
                finishPan();
                session.recenter(mode == Mode.MINI);
                refreshCursor();
                reportViewportIfChanged();
                return true;
            case M:
                if (preview()) {
                    show(mode == Mode.MINI ? Mode.FULL : Mode.MINI);
                    return true;
                }
                return false;
            case F:
            case N:
                return true;
            case R:
                navigate();
                return true;
            default:
                return false;
        }
    }

    /**
     * Opens search or pin naming after key release unless the key is bound to the world map action.
     *
     * @param key released key
     * @param modifiers active keyboard modifiers
     * @return true when the release was consumed by a map binding or opened an edit field
     */
    @Override
    protected boolean onKeyReleased(Key key, Modifiers modifiers) {
        if (editing || mode == Mode.CLOSED) {
            return false;
        }
        if ((key == Key.F || key == Key.N) && !preview()) {
            MapBinding binding = owner.binding();
            if (binding != null && binding.matches(key, modifiers)) {
                return true;
            }
        }
        if (key == Key.F) {
            beginSearch();
            return true;
        }
        if (key == Key.N) {
            beginPin(null);
            return true;
        }
        return false;
    }

    /**
     * Appends printable Unicode input while editing, up to fifty code points.
     *
     * @param codepoint typed Unicode code point
     * @return true when the typed character was consumed
     */
    @Override
    protected boolean onCharTyped(int codepoint) {
        if (!editing || mode == Mode.CLOSED || input == null) {
            return false;
        }
        if (!isPrintable(codepoint)) {
            return false;
        }
        if (input.codePointCount(0, input.length()) >= MAX_INPUT_CODE_POINTS) {
            return true;
        }
        input.appendCodePoint(codepoint);
        searchMiss = false;
        return true;
    }

    private void drawMap(RenderManager renderer, Font font, Rect map, boolean mini) {
        if (map.isEmpty()) {
            return;
        }
        if (mini && round()) {
            Point center = map.center();
            float radius = Math.min(map.width(), map.height()) / 2f;
            renderer.pushMaskEllipse(center, radius, radius);
            try {
                renderer.withClip(map, () -> painter.draw(renderer, font, session, mini, map));
            } finally {
                renderer.popMask();
            }
            return;
        }
        renderer.withClip(map, () -> painter.draw(renderer, font, session, mini, map));
    }

    void commitInput() {
        finishPan();
        String text = input == null ? "" : input.toString().trim();
        if (naming) {
            MapScene.Point location = pendingPinPoint != null ? pendingPinPoint : cursor;
            cancelEditing();
            if (location == null) {
                return;
            }
            savePin(text, location);
            return;
        }
        if (text.isEmpty()) {
            return;
        }
        MapScene.Point found = session.find(text);
        if (found == null) {
            searchMiss = true;
            return;
        }
        cancelEditing();
        session.camera(mode == Mode.MINI).center(found.x(), found.y());
        select(found);
        refreshCursor();
        reportViewportIfChanged();
    }

    private void savePin(String name, MapScene.Point location) {
        if (session.addPin(name, location) == null) {
            message = tr("notice.limit");
        } else {
            select(location);
            message = tr("notice.pin");
            saveProfile();
        }
    }

    private void saveProfile() {
        syncProfile();
        if (profile != null) {
            profile.flush();
        }
    }

    void cancelEditing() {
        editing = false;
        naming = false;
        input = null;
        pendingPinPoint = null;
    }

    private void deleteLastCodePoint() {
        if (input == null || input.length() == 0) {
            return;
        }
        int count = input.codePointCount(0, input.length());
        int start = input.offsetByCodePoints(0, count - 1);
        input.delete(start, input.length());
    }

    private static String previewActionMessage(MapContext.Action action) {
        if (action == null) {
            return tr("preview.action");
        }
        switch (action) {
            case PING_FACTION:
                return tr("preview.factionPing");
            case PING_HOUSE:
                return tr("preview.housePing");
            case SHARE_FACTION:
                return tr("preview.factionShare");
            case SHARE_HOUSE:
                return tr("preview.houseShare");
            case TELEPORT:
                return tr("preview.teleport");
            case TO_PLAYER:
                return tr("preview.toPlayer");
            case BRING:
                return tr("preview.bring");
            case ZONES:
                return tr("preview.zones");
            default:
                return tr("preview.action");
        }
    }

    void finishDrawing() {
        endStroke();
        session.selectTool(MapJournal.Tool.PAN);
    }

    private void endStroke() {
        pendingStrokeStart = null;
        if (strokeActive) {
            session.journal().end();
            strokeActive = false;
        }
    }

    private void syncProfile() {
        WorldProfile profileStore = profile;
        if (profileStore == null) {
            return;
        }
        MapProfile latest = session.profile(miniLayout.state());
        MapProfile external = profileStore.current();
        boolean localChanged = latest != previousProfile;
        boolean externalChanged = external != null && external != previousExternal;
        if (localChanged) {
            MapProfile merged = profileStore.update(previousProfile, latest);
            if (merged == null) {
                return;
            }
            if (latest == null || !Objects.equals(merged.pins(), latest.pins())) {
                session.restorePins(merged.pins());
                MapProfile synced = session.profile(miniLayout.state());
                previousProfile = synced != null ? synced : merged;
            } else {
                previousProfile = latest != null ? latest : merged;
            }
            previousExternal = merged;
        } else if (externalChanged) {
            if (latest == null || !Objects.equals(external.pins(), latest.pins())) {
                session.restorePins(external.pins());
                MapProfile synced = session.profile(miniLayout.state());
                previousProfile = synced != null ? synced : external;
            } else if (latest != null) {
                previousProfile = latest;
            }
            previousExternal = external;
        }
    }

    private void seedPreviewJournal() {
        MapScene.Point origin = session.player();
        if (origin == null) {
            return;
        }
        MapJournal journal = session.journal();
        journal.sample(origin);
        journal.sample(new MapScene.Point(origin.x() + 28.0, origin.y() + 12.0));
        journal.sample(new MapScene.Point(origin.x() + 62.0, origin.y() + 24.0));
        journal.sample(new MapScene.Point(origin.x() + 96.0, origin.y() + 16.0));
        journal.sample(new MapScene.Point(origin.x() + 128.0, origin.y() - 6.0));
        session.automatic(MapSession.Category.DEATH,
                new MapScene.Point(origin.x() - 42.0, origin.y() + 38.0));
        session.automatic(MapSession.Category.PARKING,
                new MapScene.Point(origin.x() + 118.0, origin.y() + 48.0));
    }

    private void dragMiniHandle(float x, float y) {
        float width = bounds().width();
        float height = bounds().height();
        if (width <= 0f || height <= 0f) {
            return;
        }
        if (activeMiniHandle == MiniHandle.MOVE) {
            miniLayout.move(x - miniHandleOffsetX, y - miniHandleOffsetY, width, height);
            return;
        }
        if (activeMiniHandle == MiniHandle.RESIZE) {
            float right = x - miniHandleOffsetX;
            float bottom = y - miniHandleOffsetY;
            float deltaX = right - (miniHandleX + miniHandleSize);
            float deltaY = bottom - (miniHandleY + miniHandleSize);
            float change = Math.abs(deltaX) >= Math.abs(deltaY) ? deltaX : deltaY;
            float size = Math.max(MINI_MIN_GESTURE_SIZE, miniHandleSize + change);
            if (Float.isFinite(size)) {
                miniLayout.resize(size, width, height);
            }
        }
    }

    private void rotateBy(double radians) {
        if (mode == Mode.CLOSED) {
            return;
        }
        finishPan();
        if (mode == Mode.MINI) {
            double angle = normalizeAngle(session.camera(true).angle() + radians);
            miniLayout.manualRotation(angle);
            applyMini();
        } else {
            session.camera(false).rotateAt(0.0, 0.0, radians);
        }
        refreshCursor();
        reportViewportIfChanged();
    }

    private void zoomAt(float x, float y, double factor) {
        Rect map = mapBounds();
        if (map.isEmpty() || !Double.isFinite(factor) || factor <= 0.0) {
            return;
        }
        double dx = x - (map.x() + map.width() / 2.0);
        double dy = y - (map.y() + map.height() / 2.0);
        if (mode == Mode.MINI) {
            MapCamera camera = session.camera(true);
            camera.zoomAt(dx, dy, factor);
            double scale = camera.scale();
            if (!Double.isFinite(scale) || scale <= 0.0) {
                return;
            }
            miniLayout.manualZoom(scale);
            applyMini();
        } else {
            session.camera(false).zoomAt(dx, dy, factor);
        }
        refreshCursor();
        reportViewportIfChanged();
    }

    private void recordPointer(float x, float y) {
        chrome.hover(x, y);
        lastPointerX = x;
        lastPointerY = y;
        hasPointer = true;
    }

    private void updateCursor(float x, float y) {
        recordPointer(x, y);
        refreshCursor();
    }

    private void refreshCursor() {
        if (!hasPointer) {
            return;
        }
        MapScene.Point point = worldAt(lastPointerX, lastPointerY);
        if (point != null) {
            cursor = point;
        }
    }

    private MapScene.Point worldAt(float x, float y) {
        if (mode == Mode.CLOSED) {
            return null;
        }
        Rect map = mapBounds();
        if (map.isEmpty()) {
            return null;
        }
        double dx = x - (map.x() + map.width() / 2.0);
        double dy = y - (map.y() + map.height() / 2.0);
        MapCamera camera = session.camera(mode == Mode.MINI);
        return new MapScene.Point(camera.worldX(dx, dy), camera.worldY(dx, dy));
    }

    private void releaseFocusIfOwned() {
        if (isFocused()) {
            AvrixUi.manager().focus(null);
        }
    }

    private void finishPan() {
        if (mode == Mode.FULL) {
            if (pan.hasPending()) {
                pan.finish(session.camera(false));
                refreshCursor();
            }
        } else {
            pan.reset();
        }
    }

    private void resetViewportReport() {
        lastViewportX = Double.NaN;
        lastViewportY = Double.NaN;
        lastViewportSpan = Double.NaN;
        lastViewportMode = null;
    }

    private void reportViewportIfChanged() {
        if (owner == null || (mode != Mode.FULL && mode != Mode.MINI)) {
            return;
        }
        Rect map = mapBounds();
        if (map.isEmpty()) {
            return;
        }
        boolean mini = mode == Mode.MINI;
        MapCamera camera = session.camera(mini);
        double scale = camera.scale();
        if (!Double.isFinite(scale) || scale <= 0.0) {
            return;
        }
        double centerX = camera.x();
        double centerY = camera.y();
        double span = Math.hypot(map.width(), map.height()) / scale;
        if (!Double.isFinite(span) || span <= 0.0) {
            return;
        }
        if (mode == lastViewportMode
                && centerX == lastViewportX && centerY == lastViewportY
                && span == lastViewportSpan) {
            return;
        }
        lastViewportMode = mode;
        lastViewportX = centerX;
        lastViewportY = centerY;
        lastViewportSpan = span;
        owner.viewport(new MapScene.Point(centerX, centerY), span, mini);
    }

    private void updateLocalPerson(List<MapScene.Person> people) {
        if (people == null || people.isEmpty()) {
            return;
        }
        MapScene.Person local = null;
        for (MapScene.Person person : people) {
            if (person != null && person.local()) {
                local = person;
                break;
            }
        }
        if (local == null) {
            local = people.getFirst();
        }
        if (local == null) {
            return;
        }
        if (local.point() != null) {
            localPlayerPoint = local.point();
        }
        double heading = local.heading();
        localHeading = Double.isFinite(heading) ? heading : 0.0;
        double speed = local.speedKph();
        localSpeedKph = Double.isFinite(speed) ? speed : 0.0;
    }

    private static MapScene sessionSeedScene(MapScene scene, List<MapScene.Person> people) {
        if (hasLocalPerson(scene.people())) {
            return scene;
        }
        return new MapScene(scene.areas(), scene.roads(), scene.places(), people);
    }

    private static boolean hasLocalPerson(List<MapScene.Person> people) {
        for (MapScene.Person person : people) {
            if (person.local()) {
                return true;
            }
        }
        return false;
    }

    private static double normalizeAngle(double radians) {
        double normalized = Math.IEEEremainder(radians, Math.PI * 2.0);
        return normalized == 0.0 ? 0.0 : normalized;
    }

    private static boolean isPrintable(int codepoint) {
        if (!Character.isValidCodePoint(codepoint) || Character.isISOControl(codepoint)) {
            return false;
        }
        int type = Character.getType(codepoint);
        return type != Character.CONTROL && type != Character.FORMAT
                && type != Character.SURROGATE && type != Character.UNASSIGNED;
    }
}
