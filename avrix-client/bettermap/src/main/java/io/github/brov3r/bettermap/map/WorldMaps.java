package io.github.brov3r.bettermap.map;

import static io.github.brov3r.bettermap.map.MapLocale.tr;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.ui.AvrixUi;
import com.avrix.api.ui.OverlayAvailabilityReason;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.integration.LuaReturn;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameWindow;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatMessage;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.worldMap.WorldMapVisited;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Game-thread controller for the live BetterMap world map and minimap, including its Lua bridge.
 */
public final class WorldMaps {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldMaps.class);
    private static final long SAMPLE_INTERVAL_NANOS = 200_000_000L;
    private static final long OVERVIEW_FOG_INTERVAL_NANOS = 1_000_000_000L;

    private final PluginData owner;
    private final Object profileLock = new Object();
    private final WorldControls controls = new WorldControls();
    private final AtomicLong generation = new AtomicLong();
    private final AtomicLong overlayEpoch = new AtomicLong();
    private final AtomicLong worldGeneration = new AtomicLong();
    private final ConcurrentLinkedQueue<ActionRequest> actionRequests = new ConcurrentLinkedQueue<>();

    private volatile boolean shutdown;
    private volatile boolean alive;
    private volatile boolean allowedState;
    private volatile MapAccess access = new MapAccess(true, false);
    private volatile boolean bridgePresent;
    private volatile boolean disabled;
    private volatile boolean renderFailed;
    private volatile long attachedGeneration = -1L;
    private volatile boolean overlayAvailable;
    private volatile boolean overlayLost;
    private volatile MapScene scene;
    private volatile Viewport viewport;
    private volatile Request request;
    private volatile MapBinding binding;
    private volatile RenderState renderState;

    private WorldFog fog;
    private MapReveal sampledReveal = MapReveal.NONE;
    private List<MapScene.Person> people = List.of();
    private volatile HudProjection projection;
    private volatile MapScene.Person tracked;
    private MapContext context = MapContext.empty();
    private boolean contextPopulated;
    private volatile WorldProfile profile;
    private IsoWorld profileWorld;
    private boolean profileMiniLoaded;
    private WorldContext worldContext;
    private IsoWorld contextWorld;
    private boolean overviewFogValid;
    private int overviewFogMinX;
    private int overviewFogMinY;
    private int overviewFogMaxX;
    private int overviewFogMaxY;
    private long overviewFogNanos;

    private MapPreview widget;
    private long widgetGeneration = -1L;
    private long renderedDataVersion = -1L;
    private long renderedDisplayVersion = -1L;
    private MapPreview.Mode renderedMode = MapPreview.Mode.CLOSED;

    private IsoWorld world;
    private WorldAtlas atlas;
    private MapWindow previousFullWindow;
    private boolean dataSession;
    private boolean waitingForPlayer;
    private boolean fullOpen;
    private boolean miniRequested = true;
    private MapPreview.Mode mode = MapPreview.Mode.CLOSED;
    private Double shownX;
    private Double shownY;
    private Double shownZoom;
    private long dataVersion;
    private long displayVersion;
    private long lastSampleNanos;
    private boolean forceSample;

    /**
     * Creates an idle world map controller without a persistent world profile.
     */
    public WorldMaps() {
        this(null);
    }

    /**
     * Creates an idle world map controller that can persist per-world state through the plugin data owner.
     *
     * @param owner plugin metadata and data directory supplied by the loader, or null for no profile
     */
    public WorldMaps(PluginData owner) {
        this.owner = owner;
        this.profileMiniLoaded = owner == null;
        overlayAvailable = AvrixUi.isReady();
    }

    /**
     * Marks the controller as shut down, cleaning up on the game thread or scheduling cleanup for the next game
     * tick when called from another thread, and requests removal of the map widget.
     */
    public void shutdown() {
        synchronized (profileLock) {
            if (shutdown) {
                return;
            }
            shutdown = true;
            WorldProfile profileToClose = profile;
            profile = null;
            closeProfileInstance(profileToClose);
        }
        try {
            if (isGameThread()) {
                try {
                    cleanupSession();
                } catch (RuntimeException exception) {
                    LOGGER.error("BetterMap cleanup failed during shutdown", exception);
                }
            } else if (GameWindow.gameThread != null && !GameWindow.gameThreadExited && alive) {
                try {
                    Scheduler.get().runNextTick(this, this::cleanupScheduledForShutdown);
                } catch (RejectedExecutionException exception) {
                    LOGGER.warn("Failed to schedule BetterMap shutdown cleanup", exception);
                }
            }
        } finally {
            finishShutdown();
        }
    }

    private void finishShutdown() {
        attachedGeneration = -1L;
        worldGeneration.incrementAndGet();
        long gen = generation.incrementAndGet();
        request = null;
        viewport = null;
        actionRequests.clear();
        renderState = new RenderState(gen, false, null, null, List.of(),
                MapPreview.Mode.CLOSED, null, null, null, 0L, 0L, null, MapContext.empty());
        scheduleWidgetRemoval();
    }

    private void cleanupScheduledForShutdown() {
        try {
            cleanupSession();
        } catch (RuntimeException exception) {
            LOGGER.error("BetterMap cleanup failed during shutdown", exception);
        } finally {
            scheduleWidgetRemoval();
        }
    }

    private void scheduleWidgetRemoval() {
        if (!AvrixUi.isReady()) {
            return;
        }
        long gen = generation.get();
        long epoch = overlayEpoch.get();
        try {
            AvrixUi.run(() -> renderSync(gen, epoch));
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to schedule BetterMap widget removal during shutdown", exception);
        }
    }

    /**
     * Reports whether BetterMap can handle map requests for the active local player.
     *
     * @return true when the session, overlay, permissions, atlas scene and attached widget are ready
     */
    public boolean ready() {
        return !shutdown && alive && !disabled && !renderFailed && allowedState && profileReady()
                && overlayAvailable && scene != null && isAttached() && hasLivingPlayer() && AvrixUi.isReady();
    }

    private boolean isAttached() {
        return attachedGeneration == generation.get();
    }

    /**
     * Opens the full-screen world map view for the requested local player.
     *
     * @param playerNum index of the local player, only slot 0 is supported
     * @param x optional world X center for the full-screen view
     * @param y optional world Y center for the full-screen view
     * @param zoom optional native zoom level for the full-screen view
     * @return true when the request was accepted or the map is explicitly forbidden, otherwise false for
     *         vanilla fallback
     */
    public boolean show(int playerNum, Double x, Double y, Double zoom) {
        if (playerNum != 0 || shutdown) {
            return false;
        }
        try {
            if (!alive) {
                return false;
            }
            if (disabled || renderFailed || !hasLivingPlayer()) {
                return false;
            }
            if (!ownsMaps() || !profileReady()) {
                return false;
            }
            access = WorldPlayers.access();
            if (!access.allowed()) {
                allowedState = false;
                if (dataSession || fullOpen) {
                    teardownData();
                }
                return true;
            }
            if (!ready() || IsoWorld.instance != world) {
                return false;
            }
            binding = MapBinding.capture();
            if (!fullOpen) {
                controls.enable();
                fullOpen = true;
                previousFullWindow = null;
            }
            shownX = x;
            shownY = y;
            shownZoom = zoom;
            viewport = null;
            request = null;
            mode = MapPreview.Mode.FULL;
            displayVersion++;
            forceSample = true;
            publishRenderState();
            requestSync();
            return true;
        } catch (RuntimeException exception) {
            failOperation("show", exception);
            return false;
        }
    }

    /**
     * Closes the active full-screen world map view and returns to the minimap when it is enabled.
     *
     * @return true only when the full-screen view was active and is now closing
     */
    public boolean hide() {
        if (shutdown || !alive || !fullOpen) {
            return false;
        }
        try {
            closeFull();
            return true;
        } catch (RuntimeException exception) {
            failOperation("hide", exception);
            return false;
        }
    }

    /**
     * Toggles the minimap preference for the requested local player.
     *
     * @param playerNum index of the local player, only slot 0 is supported
     * @return true when the toggle was accepted
     */
    public boolean toggleMini(int playerNum) {
        if (playerNum != 0 || shutdown) {
            return false;
        }
        try {
            if (!miniActionAllowed()) {
                return false;
            }
            updateMiniRequested(!miniRequested);
            updateDesiredMode();
            return true;
        } catch (RuntimeException exception) {
            failOperation("toggleMini", exception);
            return false;
        }
    }

    /**
     * Ensures the minimap is enabled for the requested local player without toggling it off again.
     *
     * @param playerNum index of the local player, only slot 0 is supported
     * @return true when the minimap preference was accepted
     */
    public boolean focusMini(int playerNum) {
        if (playerNum != 0 || shutdown) {
            return false;
        }
        try {
            if (!miniActionAllowed()) {
                return false;
            }
            updateMiniRequested(true);
            updateDesiredMode();
            return true;
        } catch (RuntimeException exception) {
            failOperation("focusMini", exception);
            return false;
        }
    }

    /**
     * Returns the latest captured vanilla map key binding snapshot for the map widget.
     *
     * @return volatile key binding snapshot, or null before the first accepted full-screen opening
     */
    MapBinding binding() {
        return binding;
    }

    /**
     * Records a display mode request raised by the map widget on the render thread.
     *
     * @param requestedMode requested display mode, or null to close the map
     */
    void request(MapPreview.Mode requestedMode) {
        if (shutdown) {
            return;
        }
        long currentGeneration = generation.get();
        if (widgetGeneration != currentGeneration) {
            return;
        }
        MapPreview.Mode next = requestedMode == null ? MapPreview.Mode.CLOSED : requestedMode;
        request = new Request(next, currentGeneration, renderedDisplayVersion, renderedMode);
    }

    /**
     * Records the latest viewport center and diagonal span reported by the map widget for either mode.
     *
     * @param center viewport center in world coordinates
     * @param span viewport diagonal span in world tiles
     * @param mini whether the source viewport is the minimap
     */
    void viewport(MapScene.Point center, double span, boolean mini) {
        if (center == null || shutdown) {
            return;
        }
        long currentGeneration = generation.get();
        if (widgetGeneration != currentGeneration) {
            return;
        }
        viewport = new Viewport(center, span, mini, currentGeneration, renderedDisplayVersion);
    }

    /**
     * Queues a map context action request raised by the map widget on the render thread.
     *
     * @param requestedAction action request to process on the game thread
     */
    void action(MapContext.Request requestedAction) {
        if (requestedAction == null || shutdown) {
            return;
        }
        long currentGeneration = generation.get();
        if (widgetGeneration != currentGeneration) {
            return;
        }
        ActionRequest tagged = new ActionRequest(requestedAction, currentGeneration,
                renderedDisplayVersion, renderedMode);
        if (!actionRequests.contains(tagged)) {
            actionRequests.add(tagged);
        }
    }

    /**
     * Requests graceful release of the world map after the widget reports a rendering failure.
     */
    void failed() {
        if (widget == null || widgetGeneration != generation.get()) {
            return;
        }
        failRender(null);
    }

    /**
     * Starts a new world session and resets all per-world state.
     */
    @SubscribeEvent("OnGameStart")
    private void onGameStart() {
        if (shutdown) {
            return;
        }
        try {
            teardownData();
            closeProfile();
            clearWorldContext();
            resetForNewWorld();
            world = IsoWorld.instance;
            alive = true;
            forceSample = true;
            lastSampleNanos = 0L;
        } catch (RuntimeException exception) {
            failOperation("OnGameStart", exception);
        }
    }

    /**
     * Tears down sampled world state when the main local player dies and waits for respawn.
     *
     * @param player player whose death was reported by the game
     */
    @SubscribeEvent("OnPlayerDeath")
    private void onPlayerDeath(IsoPlayer player) {
        if (shutdown || !alive || player == null) {
            return;
        }
        try {
            if (!isMainPlayer(player)) {
                return;
            }
            WorldProfile currentProfile = currentProfile();
            if (currentProfile != null) {
                try {
                    currentProfile.death(player);
                } catch (RuntimeException exception) {
                    LOGGER.error("BetterMap world profile death handling failed", exception);
                }
            }
            teardownData();
            waitingForPlayer = true;
        } catch (RuntimeException exception) {
            failOperation("OnPlayerDeath", exception);
        }
    }

    /**
     * Flushes the current world profile when the game saves.
     */
    @SubscribeEvent("OnSave")
    private void onSave() {
        flushProfile();
    }

    /**
     * Forwards chat messages to the world context when the map world is active and allowed.
     *
     * @param message chat message added by the game
     * @param tabId chat tab identifier supplied by the game
     */
    @SubscribeEvent("OnAddMessage")
    private void onAddMessage(ChatMessage message, int tabId) {
        if (shutdown || message == null || !alive || !allowedState) {
            return;
        }
        if (isGameThread()) {
            receiveChatMessage(message);
            return;
        }
        long expectedWorldGeneration = worldGeneration.get();
        try {
            Scheduler.get().runNextTick(this, () -> {
                if (shutdown || expectedWorldGeneration != worldGeneration.get()) {
                    return;
                }
                receiveChatMessage(message);
            });
        } catch (RejectedExecutionException exception) {
            LOGGER.warn("Failed to schedule BetterMap chat message delivery", exception);
        }
    }

    private void receiveChatMessage(ChatMessage message) {
        if (shutdown || !alive || !allowedState) {
            return;
        }
        WorldContext currentContext = currentWorldContext();
        if (currentContext != null) {
            currentContext.receive(message);
        }
    }

    /**
     * Samples world state and processes widget requests on the game thread, even while paused.
     *
     * @param ticks current game tick number supplied by the event
     */
    @SubscribeEvent("OnTickEvenPaused")
    private void tick(double ticks) {
        if (shutdown) {
            return;
        }
        try {
            tickSafe();
        } catch (RuntimeException exception) {
            failOperation("tick", exception);
        }
    }

    // The camera moves between atlas updates. Publish it separately without rebuilding the scene.
    @SubscribeEvent("OnPreUIDraw")
    private void updateProjection() {
        if (shutdown || !alive || !dataSession || !isAttached() || !ownsMaps()) {
            projection = null;
            tracked = null;
            return;
        }
        IsoPlayer player = mainPlayer();
        tracked = player == null || mode == MapPreview.Mode.CLOSED ? null : WorldPlayers.localPerson(player, true);
        projection = mode == MapPreview.Mode.FULL ? null : HudProjection.capture(player);
    }

    MapScene.Person tracked() {
        return tracked;
    }

    HudProjection projection() {
        return projection;
    }

    /**
     * Restores game-side state and releases the world map when entering the main menu.
     */
    @SubscribeEvent("OnMainMenuEnter")
    private void onMainMenuEnter() {
        cleanupFromEvent("OnMainMenuEnter");
    }

    /**
     * Restores game-side state and releases the world map when disconnecting from a session.
     */
    @SubscribeEvent("OnDisconnect")
    private void onDisconnect() {
        cleanupFromEvent("OnDisconnect");
    }

    /**
     * Tracks overlay availability changes and discards render work from a lost overlay generation.
     *
     * @param available whether the overlay can accept widget operations after the transition
     * @param reason reason for the availability transition
     * @param overlayGeneration overlay generation that produced the transition
     */
    @SubscribeEvent(AvrixEvents.OVERLAY_AVAILABILITY_CHANGED)
    private void onOverlayAvailabilityChanged(boolean available, OverlayAvailabilityReason reason,
            long overlayGeneration) {
        overlayAvailable = available;
        overlayEpoch.incrementAndGet();
        if (!available) {
            widget = null;
            widgetGeneration = -1L;
            renderedDataVersion = -1L;
            renderedDisplayVersion = -1L;
            renderedMode = MapPreview.Mode.CLOSED;
            attachedGeneration = -1L;
            request = null;
            viewport = null;
            overlayLost = true;
        }
    }

    private void tickSafe() {
        if (!alive) {
            return;
        }
        if (GameWindow.serverDisconnected) {
            cleanupSession();
            return;
        }
        long now = System.nanoTime();
        boolean uiReady = AvrixUi.isReady();
        if (overlayLost) {
            overlayLost = false;
            if (dataSession || fullOpen) {
                teardownData();
            } else {
                request = null;
            }
        }
        if (!uiReady) {
            if (dataSession || fullOpen) {
                teardownData();
            }
            overlayAvailable = false;
            return;
        }
        overlayAvailable = true;

        IsoWorld currentWorld = IsoWorld.instance;
        if (currentWorld == null) {
            cleanupSession();
            return;
        }
        if (currentWorld != world) {
            teardownData();
            closeProfile();
            clearWorldContext();
            resetForNewWorld();
            world = currentWorld;
            alive = true;
        }
        if (world == null) {
            world = currentWorld;
        }

        if (renderFailed) {
            handleRenderFailure();
            return;
        }
        if (disabled) {
            return;
        }

        access = WorldPlayers.access();
        if (!access.allowed()) {
            if (allowedState || dataSession || fullOpen) {
                allowedState = false;
                teardownData();
            } else {
                allowedState = false;
            }
            return;
        }
        if (!allowedState) {
            allowedState = true;
            forceSample = true;
        }

        if (!luaBridgeReady()) {
            if (bridgePresent) {
                LOGGER.warn("BetterMap Lua bridge is unavailable; falling back to the vanilla map");
            }
            bridgePresent = false;
            if (dataSession || fullOpen) {
                teardownData();
            }
            waitingForPlayer = false;
            return;
        }
        if (!bridgePresent) {
            bridgePresent = true;
            LOGGER.info("BetterMap world bridge ready (multiplayer={}, full map allowed={})",
                    WorldPlayers.connectedClient(), access.allowed());
            forceSample = true;
        }

        if (waitingForPlayer) {
            if (lastSampleNanos != 0L && now - lastSampleNanos < SAMPLE_INTERVAL_NANOS) {
                return;
            }
            lastSampleNanos = now;
            List<MapScene.Person> probe = WorldPlayers.snapshot(0);
            if (probe == null || probe.isEmpty()) {
                return;
            }
            waitingForPlayer = false;
            forceSample = true;
        }

        if (!dataSession) {
            startDataSession();
        }
        if (!dataSession) {
            return;
        }
        if (!profileReady()) {
            forceSample = true;
            return;
        }
        WorldProfile activeProfile = currentProfile();
        if (activeProfile != null && !profileMiniLoaded) {
            miniRequested = activeProfile.mini();
            profileMiniLoaded = true;
            forceSample = true;
        }

        boolean ownsMaps = ownsMaps();
        if (!ownsMaps && fullOpen) {
            controls.restore();
            fullOpen = false;
            viewport = null;
            request = null;
        }
        if (!ownsMaps && contextPopulated) {
            projection = null;
            context = MapContext.empty();
            contextPopulated = false;
            dataVersion++;
            publishRenderState();
            requestSync();
        }

        Request pending = request;
        if (pending != null) {
            request = null;
            if (ownsMaps && isCurrentRequest(pending) && ready()) {
                handleRequest(pending.mode());
                if (!dataSession || shutdown) {
                    return;
                }
            }
        }
        processAction();

        updateDesiredMode();

        if (forceSample || lastSampleNanos == 0L || now - lastSampleNanos >= SAMPLE_INTERVAL_NANOS) {
            sampleData();
            forceSample = false;
            lastSampleNanos = now;
            if (!dataSession) {
                return;
            }
        }

        if (scene != null && !isAttached() && overlayAvailable && AvrixUi.isReady()) {
            publishRenderState();
            requestSync();
        }
    }

    private void startDataSession() {
        if (world == null) {
            return;
        }
        if (profile != null && profileWorld != world) {
            closeProfile();
        }
        if (worldContext != null && contextWorld != world) {
            clearWorldContext();
        }
        if (owner != null) {
            synchronized (profileLock) {
                if (shutdown) {
                    return;
                }
                if (profile == null) {
                    if (!allowedState || !hasLivingPlayer()) {
                        return;
                    }
                    profile = new WorldProfile(owner);
                    profileWorld = world;
                    profileMiniLoaded = false;
                }
            }
        }
        if (shutdown) {
            return;
        }
        if (worldContext == null) {
            worldContext = new WorldContext();
            contextWorld = world;
        }
        atlas = new WorldAtlas();
        dataSession = true;
        scene = null;
        fog = null;
        people = List.of();
        projection = null;
        context = MapContext.empty();
        contextPopulated = false;
        lastSampleNanos = 0L;
        forceSample = true;
    }

    private void updateDesiredMode() {
        if (fullOpen) {
            return;
        }
        MapPreview.Mode next = ownsMaps() && access.miniVisible(miniRequested)
                ? MapPreview.Mode.MINI : MapPreview.Mode.CLOSED;
        if (mode == next) {
            return;
        }
        forceSample = true;
        previousFullWindow = null;
        mode = next;
        viewport = null;
        displayVersion++;
        publishRenderState();
        requestSync();
    }

    private boolean isCurrentRequest(Request pending) {
        return pending.generation() == generation.get()
                && pending.displayVersion() == displayVersion
                && pending.sourceMode() == mode;
    }

    private static boolean ownsMaps() {
        KahluaTable env = LuaManager.env;
        return env != null && Boolean.TRUE.equals(env.rawget("BetterMapOwnsMaps"));
    }

    private static IsoPlayer mainPlayer() {
        IsoPlayer[] players = IsoPlayer.players;
        if (players == null || players.length == 0) {
            return null;
        }
        IsoPlayer player = players[0];
        return player != null && !player.isDead() ? player : null;
    }

    private static boolean hasLivingPlayer() {
        return mainPlayer() != null;
    }

    private static boolean isMainPlayer(IsoPlayer player) {
        IsoPlayer[] players = IsoPlayer.players;
        return players != null && players.length > 0 && players[0] == player;
    }

    boolean miniAllowed() {
        return fullAllowed();
    }

    boolean fullAllowed() {
        return allowedState && access.allowed();
    }

    private void updateMiniRequested(boolean requested) {
        if (miniRequested == requested) {
            return;
        }
        miniRequested = requested;
        WorldProfile current = currentProfile();
        if (current != null && current.ready()) {
            current.mini(requested);
        }
    }

    private WorldProfile currentProfile() {
        WorldProfile current = profile;
        return current != null && profileWorld == world ? current : null;
    }

    private boolean profileReady() {
        if (owner == null) {
            return true;
        }
        WorldProfile current = currentProfile();
        return current != null && current.ready();
    }

    private WorldContext currentWorldContext() {
        WorldContext current = worldContext;
        return current != null && contextWorld == world ? current : null;
    }

    private void flushProfile() {
        WorldProfile current = profile;
        if (current == null) {
            return;
        }
        try {
            current.flush();
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to flush BetterMap world profile", exception);
        }
    }

    private void closeProfile() {
        synchronized (profileLock) {
            WorldProfile current = profile;
            profile = null;
            profileWorld = null;
            profileMiniLoaded = owner == null;
            closeProfileInstance(current);
        }
    }

    private void closeProfileInstance(WorldProfile current) {
        if (current == null) {
            return;
        }
        try {
            current.close();
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to close BetterMap world profile", exception);
        }
    }

    private void clearWorldContext() {
        worldGeneration.incrementAndGet();
        WorldContext current = worldContext;
        worldContext = null;
        contextWorld = null;
        context = MapContext.empty();
        contextPopulated = false;
        if (current == null) {
            return;
        }
        try {
            current.clear();
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to clear BetterMap world context", exception);
        }
    }

    private static boolean isGameThread() {
        return GameWindow.gameThread != null && Thread.currentThread() == GameWindow.gameThread;
    }

    private void handleRequest(MapPreview.Mode requested) {
        switch (requested) {
            case FULL -> handleFullRequest();
            case MINI -> {
                if (!miniAllowed()) {
                    return;
                }
                if (fullOpen) {
                    controls.restore();
                    fullOpen = false;
                    viewport = null;
                }
                updateMiniRequested(true);
                updateDesiredMode();
            }
            case CLOSED -> {
                if (fullOpen) {
                    closeFull();
                } else {
                    updateMiniRequested(false);
                    updateDesiredMode();
                }
            }
            default -> LOGGER.warn("Ignoring unknown BetterMap display mode request {}", requested);
        }
    }

    private void processAction() {
        ActionRequest pending;
        while ((pending = actionRequests.poll()) != null) {
            if (!ownsMaps() || !ready() || mode != MapPreview.Mode.FULL || !fullOpen) {
                continue;
            }
            if (pending.generation() != generation.get()
                    || pending.displayVersion() != displayVersion
                    || pending.sourceMode() != mode) {
                continue;
            }
            MapAccess access = WorldPlayers.access();
            if (access == null || !access.allowed()) {
                continue;
            }
            WorldContext currentContext = currentWorldContext();
            if (currentContext == null) {
                sendFeedback(tr("notice.unavailable"), pending.generation());
                forceSample = true;
                return;
            }
            boolean ok = currentContext.execute(pending.action(), fog);
            MapContext.Action action = pending.action().action();
            if (ok && closesFull(action)) {
                closeFull();
            } else {
                sendFeedback(ok ? feedback(action) : tr("notice.unavailable"), pending.generation());
            }
            forceSample = true;
            return;
        }
    }

    private static String feedback(MapContext.Action action) {
        return switch (action) {
            case REVEAL_MAP -> tr("notice.mapRevealed");
            case REVEAL_AREA -> tr("notice.areaRevealed", MapReveal.RADIUS);
            case RESTORE_FOG -> tr("notice.fogRestored");
            default -> tr("notice.sent");
        };
    }

    private static boolean closesFull(MapContext.Action action) {
        return action == MapContext.Action.ZONES || action == MapContext.Action.TELEPORT
                || action == MapContext.Action.TO_PLAYER;
    }

    private void sendFeedback(String message, long expectedGeneration) {
        if (shutdown) {
            return;
        }
        try {
            AvrixUi.run(() -> {
                if (shutdown || expectedGeneration != generation.get()) {
                    return;
                }
                if (widgetGeneration != expectedGeneration) {
                    return;
                }
                MapPreview current = widget;
                if (current == null) {
                    return;
                }
                try {
                    current.feedback(message);
                } catch (RuntimeException exception) {
                    failRender(exception);
                }
            });
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to schedule BetterMap action feedback", exception);
        }
    }

    private void handleFullRequest() {
        if (!fullOpen && fullAllowed() && ready()) {
            toggleVanillaWorldMap();
        }
    }

    private void closeFull() {
        controls.restore();
        fullOpen = false;
        viewport = null;
        updateDesiredMode();
    }

    private void toggleVanillaWorldMap() {
        KahluaTable env = LuaManager.env;
        if (env == null) {
            LOGGER.error("BetterMap cannot open the full map because the Lua environment is unavailable");
            return;
        }
        Object mapObject = env.rawget("ISWorldMap");
        if (!(mapObject instanceof KahluaTable mapTable)) {
            LOGGER.error("BetterMap cannot open the full map because ISWorldMap is unavailable");
            return;
        }
        Object toggle = mapTable.rawget("ToggleWorldMap");
        if (toggle == null) {
            LOGGER.error("BetterMap cannot open the full map because ISWorldMap.ToggleWorldMap is unavailable");
            return;
        }
        if (LuaManager.thread == null) {
            LOGGER.error("BetterMap cannot open the full map because the Lua thread is unavailable");
            return;
        }
        try {
            LuaReturn result = LuaManager.caller.protectedCall(LuaManager.thread, toggle, 0.0);
            if (result == null) {
                LOGGER.error("BetterMap failed to invoke ISWorldMap.ToggleWorldMap: no result returned");
            } else if (!result.isSuccess()) {
                RuntimeException javaError = result.getJavaException();
                if (javaError != null) {
                    LOGGER.error("BetterMap failed to invoke ISWorldMap.ToggleWorldMap: {}",
                            result.getErrorString(), javaError);
                } else {
                    LOGGER.error("BetterMap failed to invoke ISWorldMap.ToggleWorldMap: {}",
                            result.getErrorString());
                }
            }
        } catch (RuntimeException exception) {
            LOGGER.error("BetterMap failed to invoke ISWorldMap.ToggleWorldMap", exception);
        }
    }

    private void sampleData() {
        List<MapScene.Person> snapshot = WorldPlayers.snapshot(0);
        if (snapshot == null || snapshot.isEmpty()) {
            teardownData();
            waitingForPlayer = true;
            return;
        }
        IsoPlayer player = mainPlayer();
        WorldProfile activeProfile = currentProfile();
        if (activeProfile != null && player != null) {
            WorldContext observer = currentWorldContext();
            if (observer != null) {
                observer.sampleVehicles(player, activeProfile.vehicles());
            }
            activeProfile.sample(player);
        }
        if (atlas == null || world == null) {
            return;
        }
        MapScene.Point local = snapshot.getFirst().point();
        boolean miniViewport = mode == MapPreview.Mode.MINI;
        MapScene.Point center = local;
        double span = 0.0;
        if (mode == MapPreview.Mode.FULL || miniViewport) {
            Viewport current = currentViewport(miniViewport);
            if (current != null && current.center() != null) {
                center = current.center();
                span = current.span();
            } else if (mode == MapPreview.Mode.FULL && shownX != null && shownY != null) {
                center = new MapScene.Point(shownX, shownY);
            }
        }
        double centerX = finiteOr(center.x(), local.x());
        double centerY = finiteOr(center.y(), local.y());
        IsoMetaGrid metaGrid = world.getMetaGrid();
        if (metaGrid == null) {
            return;
        }
        int worldMinX = metaGrid.getMinX();
        int worldMinY = metaGrid.getMinY();
        int worldMaxX = metaGrid.getMaxX();
        int worldMaxY = metaGrid.getMaxY();
        if (worldMinX > worldMaxX || worldMinY > worldMaxY) {
            return;
        }
        MapWindow window = MapWindow.compute(worldMinX, worldMinY, worldMaxX, worldMaxY,
                metaGrid.minNonProceduralX, metaGrid.minNonProceduralY,
                metaGrid.maxNonProceduralX, metaGrid.maxNonProceduralY,
                centerX, centerY, span, mode != MapPreview.Mode.FULL);
        window = MapWindow.select(window, previousFullWindow, mode == MapPreview.Mode.FULL,
                worldMinX, worldMinY, worldMaxX, worldMaxY, centerX, centerY, span);
        int minCellX = window.minCellX();
        int minCellY = window.minCellY();
        int maxCellX = window.maxCellX();
        int maxCellY = window.maxCellY();
        boolean overview = window.overview();
        MapScene nextScene = overview
                ? atlas.overview(minCellX, minCellY, maxCellX, maxCellY, snapshot)
                : atlas.snapshot(minCellX, minCellY, maxCellX, maxCellY, snapshot);
        if (nextScene == null) {
            return;
        }
        WorldMapVisited visited = WorldMapVisited.getInstance();
        if (visited == null) {
            return;
        }
        WorldFog nextFog = sampleFog(overview, minCellX, minCellY, maxCellX, maxCellY, visited);
        if (nextFog == null) {
            return;
        }
        if (mode == MapPreview.Mode.FULL && !overview) {
            previousFullWindow = window;
        } else {
            previousFullWindow = null;
        }
        MapContext nextContext = MapContext.empty();
        WorldContext currentContext = currentWorldContext();
        boolean ownsMaps = ownsMaps();
        boolean captureContext = ownsMaps && mode != MapPreview.Mode.CLOSED
                && currentContext != null && player != null;
        if (captureContext) {
            nextContext = currentContext.capture(player, center, span, nextFog, snapshot,
                    activeProfile == null ? null : activeProfile.current());
        }
        contextPopulated = captureContext;
        if (nextScene != scene || nextFog != fog || !Objects.equals(snapshot, people)
                || !Objects.equals(nextContext, context)) {
            scene = nextScene;
            fog = nextFog;
            people = snapshot;
            context = nextContext;
            dataVersion++;
            publishRenderState();
            requestSync();
        }
    }

    private Viewport currentViewport(boolean mini) {
        Viewport current = viewport;
        if (current == null || current.generation() != generation.get()
                || current.displayVersion() != displayVersion || current.mini() != mini) {
            return null;
        }
        return current;
    }

    private WorldFog sampleFog(boolean overview, int minCellX, int minCellY, int maxCellX, int maxCellY,
            WorldMapVisited visited) {
        WorldContext current = currentWorldContext();
        MapReveal reveal = current == null ? MapReveal.NONE : current.reveal();
        if (!reveal.equals(sampledReveal)) {
            sampledReveal = reveal;
            overviewFogValid = false;
        }
        WorldFog.Probe visible = reveal.overlay(visited::isVisited);
        if (!overview) {
            overviewFogValid = false;
            return WorldFog.capture(minCellX, minCellY, maxCellX, maxCellY,
                    visible, visited::isKnown, fog);
        }
        boolean sameBounds = overviewFogValid
                && overviewFogMinX == minCellX && overviewFogMinY == minCellY
                && overviewFogMaxX == maxCellX && overviewFogMaxY == maxCellY;
        long now = System.nanoTime();
        if (sameBounds && now - overviewFogNanos < OVERVIEW_FOG_INTERVAL_NANOS && fog != null) {
            return fog;
        }
        WorldFog captured = WorldFog.captureOverview(minCellX, minCellY, maxCellX, maxCellY,
                visible, visited::isKnown, fog);
        if (captured == null) {
            return null;
        }
        overviewFogValid = true;
        overviewFogMinX = minCellX;
        overviewFogMinY = minCellY;
        overviewFogMaxX = maxCellX;
        overviewFogMaxY = maxCellY;
        overviewFogNanos = now;
        return captured;
    }

    private void teardownData() {
        if (worldContext != null) {
            worldContext.resetReveal();
        }
        sampledReveal = MapReveal.NONE;
        flushProfile();
        controls.restore();
        actionRequests.clear();
        fullOpen = false;
        mode = MapPreview.Mode.CLOSED;
        shownX = null;
        shownY = null;
        shownZoom = null;
        viewport = null;
        request = null;
        overviewFogValid = false;
        tracked = null;
        projection = null;
        context = MapContext.empty();
        contextPopulated = false;
        previousFullWindow = null;
        dataSession = false;
        waitingForPlayer = false;
        forceSample = false;
        lastSampleNanos = 0L;
        long gen = generation.incrementAndGet();
        attachedGeneration = -1L;
        closeAtlas();
        scene = null;
        fog = null;
        people = List.of();
        dataVersion++;
        displayVersion++;
        renderState = new RenderState(gen, false, null, null, List.of(),
                MapPreview.Mode.CLOSED, null, null, null, dataVersion, displayVersion, null,
                MapContext.empty());
        requestSync();
    }

    private void cleanupSession() {
        teardownData();
        closeProfile();
        clearWorldContext();
        alive = false;
        world = null;
        allowedState = false;
        bridgePresent = false;
        disabled = false;
        renderFailed = false;
        waitingForPlayer = false;
        miniRequested = true;
        overlayLost = false;
    }

    private void resetForNewWorld() {
        miniRequested = true;
        waitingForPlayer = false;
        fullOpen = false;
        mode = MapPreview.Mode.CLOSED;
        shownX = null;
        shownY = null;
        shownZoom = null;
        viewport = null;
        request = null;
        overviewFogValid = false;
        tracked = null;
        projection = null;
        context = MapContext.empty();
        contextPopulated = false;
        disabled = false;
        renderFailed = false;
        allowedState = false;
        bridgePresent = false;
        overlayLost = false;
        forceSample = true;
        lastSampleNanos = 0L;
    }

    private void cleanupFromEvent(String stage) {
        try {
            cleanupSession();
        } catch (RuntimeException exception) {
            failOperation(stage, exception);
        }
    }

    private void handleRenderFailure() {
        if (disabled) {
            return;
        }
        disabled = true;
        teardownData();
    }

    private void failOperation(String stage, Throwable cause) {
        LOGGER.error("BetterMap {} failed; disabling BetterMap for this world", stage, cause);
        disabled = true;
        try {
            teardownData();
        } catch (RuntimeException cleanupError) {
            LOGGER.error("BetterMap cleanup failed after {}", stage, cleanupError);
        }
    }

    private boolean miniActionAllowed() {
        if (!alive || disabled || renderFailed || !hasLivingPlayer() || !ownsMaps() || !profileReady()) {
            return false;
        }
        return WorldPlayers.access().allowed() && ready();
    }

    private void closeAtlas() {
        WorldAtlas current = atlas;
        atlas = null;
        if (current == null) {
            return;
        }
        try {
            current.close();
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to close the BetterMap world atlas", exception);
        }
    }

    private void publishRenderState() {
        long gen = generation.get();
        boolean attach = dataSession && alive && allowedState && bridgePresent && !disabled && !renderFailed
                && profileReady() && scene != null && fog != null && people != null;
        Double x = mode == MapPreview.Mode.FULL ? shownX : null;
        Double y = mode == MapPreview.Mode.FULL ? shownY : null;
        Double zoom = mode == MapPreview.Mode.FULL ? shownZoom : null;
        WorldProfile profileRef = attach ? currentProfile() : null;
        MapContext contextRef = attach ? context : MapContext.empty();
        renderState = new RenderState(gen, attach, attach ? scene : null, attach ? fog : null,
                attach ? people : List.of(), mode, x, y, zoom, dataVersion, displayVersion,
                profileRef, contextRef);
    }

    private void requestSync() {
        if (shutdown) {
            return;
        }
        long gen = generation.get();
        long epoch = overlayEpoch.get();
        try {
            AvrixUi.run(() -> renderSync(gen, epoch));
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to schedule BetterMap render synchronization", exception);
        }
    }

    private void renderSync(long expectedGeneration, long expectedEpoch) {
        try {
            if (expectedGeneration != generation.get() || expectedEpoch != overlayEpoch.get()) {
                return;
            }
            if (shutdown) {
                removeWidget();
                return;
            }
            RenderState state = renderState;
            if (state == null || !state.attach() || state.generation() != expectedGeneration) {
                removeWidget();
                return;
            }
            if (!overlayAvailable || !AvrixUi.isReady()) {
                removeWidget();
                return;
            }
            MapPreview current = widget;
            if (current != null && widgetGeneration != state.generation()) {
                removeWidget();
                current = null;
            }
            if (current == null) {
                current = new MapPreview(this, state.scene(), state.fog(), state.people());
                current.bindProfile(state.profile());
                current.updateContext(state.context());
                AvrixUi.manager().add(current);
                widget = current;
                widgetGeneration = state.generation();
                renderedDataVersion = state.dataVersion();
                renderedDisplayVersion = state.displayVersion();
                renderedMode = state.mode();
                current.display(state.mode(), state.x(), state.y(), state.zoom());
                attachedGeneration = state.generation();
                return;
            }
            if (state.dataVersion() != renderedDataVersion) {
                current.updateWorld(state.scene(), state.fog(), state.people());
                current.updateContext(state.context());
                renderedDataVersion = state.dataVersion();
            }
            if (state.displayVersion() != renderedDisplayVersion) {
                renderedDisplayVersion = state.displayVersion();
                renderedMode = state.mode();
                current.display(state.mode(), state.x(), state.y(), state.zoom());
            }
        } catch (RuntimeException exception) {
            failRender(exception);
        }
    }

    private void removeWidget() {
        attachedGeneration = -1L;
        MapPreview current = widget;
        widget = null;
        widgetGeneration = -1L;
        renderedDataVersion = -1L;
        renderedDisplayVersion = -1L;
        renderedMode = MapPreview.Mode.CLOSED;
        if (current == null) {
            return;
        }
        try {
            if (AvrixUi.isReady()) {
                AvrixUi.manager().remove(current);
            }
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to remove the BetterMap world map widget", exception);
        }
    }

    private void failRender(Throwable cause) {
        if (shutdown || renderFailed) {
            return;
        }
        renderFailed = true;
        if (cause != null) {
            LOGGER.error("BetterMap map rendering failed; disabling BetterMap for this world", cause);
        } else {
            LOGGER.error("BetterMap map rendering failed; disabling BetterMap for this world");
        }
    }

    private static boolean luaBridgeReady() {
        KahluaTable env = LuaManager.env;
        if (env == null) {
            return false;
        }
        return env.rawget("BetterMapRestoreVanillaMaps") != null
                && env.rawget("BetterMapReady") != null
                && env.rawget("BetterMapShow") != null
                && env.rawget("BetterMapHide") != null
                && env.rawget("BetterMapMini") != null
                && env.rawget("BetterMapFocusMini") != null;
    }

    private static double finiteOr(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }

    /**
     * Immutable render snapshot published from the game thread to the render thread.
     *
     * @param generation world render generation for stale work rejection
     * @param attach whether the map widget should be attached
     * @param scene scene data for the map widget
     * @param fog fog data for the map widget
     * @param people people markers for the map widget
     * @param mode requested display mode
     * @param x optional full-screen center X coordinate
     * @param y optional full-screen center Y coordinate
     * @param zoom optional full-screen zoom level
     * @param dataVersion version incremented when world data changes
     * @param displayVersion version incremented when display parameters change
     * @param profile world profile bound to the widget, or null when no profile exists
     * @param context latest map context snapshot
     */
    private record RenderState(long generation, boolean attach, MapScene scene, WorldFog fog,
            List<MapScene.Person> people, MapPreview.Mode mode, Double x, Double y, Double zoom,
            long dataVersion, long displayVersion, WorldProfile profile,
            MapContext context) {
    }

    /**
     * Tagged display mode request from the map widget.
     *
     * @param mode requested display mode
     * @param generation render generation that produced the request
     * @param displayVersion rendered display version that produced the request
     * @param sourceMode mode active in the widget when the request was raised
     */
    private record Request(MapPreview.Mode mode, long generation, long displayVersion,
            MapPreview.Mode sourceMode) {
    }

    /**
     * Tagged viewport snapshot reported by the map widget.
     *
     * @param center viewport center in world coordinates
     * @param span viewport diagonal span in world tiles
     * @param mini whether the source viewport is the minimap
     * @param generation render generation that produced the viewport
     * @param displayVersion rendered display version that produced the viewport
     */
    private record Viewport(MapScene.Point center, double span, boolean mini, long generation,
            long displayVersion) {
    }

    /**
     * Tagged map context action request from the map widget.
     *
     * @param action requested context action
     * @param generation render generation that produced the request
     * @param displayVersion rendered display version that produced the request
     * @param sourceMode mode active in the widget when the request was raised
     */
    private record ActionRequest(MapContext.Request action, long generation, long displayVersion,
            MapPreview.Mode sourceMode) {
    }
}
