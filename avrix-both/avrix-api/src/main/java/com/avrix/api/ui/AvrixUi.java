package com.avrix.api.ui;

import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.ui.OverlayLifecycle.State;
import com.lixui.animation.Animator;
import com.lixui.backend.opengl.OpenGlLayer;
import com.lixui.glfw.GlfwInput;
import com.lixui.input.InputState;
import com.lixui.input.event.InputEvent;
import com.lixui.render.RenderManager;
import com.lixui.render.Viewport;
import com.lixui.text.Font;
import com.lixui.text.FontData;
import com.lixui.text.FontStyle;
import com.lixui.text.SystemFonts;
import com.lixui.theme.Theme;
import com.lixui.widget.UiContext;
import com.lixui.widget.Widget;
import com.lixui.widget.WidgetManager;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjglx.opengl.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.core.opengl.RenderThread;
import zombie.network.GameServer;

import java.nio.DoubleBuffer;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * Client-side bridge between Project Zomboid and the LixUI retained UI framework.
 * <p>
 * The overlay owns a LixUI {@link WidgetManager}, feeds it GLFW input and draws it over the
 * finished game frame. All UI state is confined to the render thread. Code that runs on the game
 * thread can use {@link #run(Runnable)} or the convenience methods to schedule work on the render
 * thread safely.
 * <p>
 * The overlay is available on clients only. Every operation is a no-op on a dedicated server.
 */
public final class AvrixUi {
    private static final Logger LOGGER = LoggerFactory.getLogger(AvrixUi.class);
    private static final float DEFAULT_FONT_SIZE = 16.0f;
    private static final float MAX_FRAME_SECONDS = 0.25f;
    private static final Object TASK_OWNER = new Object();
    private static final OverlayLifecycle LIFECYCLE = new OverlayLifecycle();
    private static final PzUiPlatform PLATFORM = new PzUiPlatform();
    private static final InputState INPUT = new InputState();
    private static final UiInputRouter INPUT_ROUTER = new UiInputRouter();

    private static OpenGlLayer backend;
    private static WidgetManager manager;
    private static GlfwInput inputAdapter;
    private static long window;
    private static long lastFrameNanos;
    private static boolean drawable;
    private static boolean managerAccessed;
    private static volatile boolean pointerBlocked;
    private static volatile boolean gameHoverBlocked;
    private static volatile boolean keyboardCaptured;

    /**
     * Prevents instantiation of the static UI facade.
     *
     * @throws UnsupportedOperationException always
     */
    private AvrixUi() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Reports whether the overlay has a ready manager with an applied initial viewport.
     * An already available overlay remains available while its window is minimized.
     *
     * @return true when the overlay can accept widget operations
     */
    public static boolean isReady() {
        return LIFECYCLE.state() == State.AVAILABLE;
    }

    /**
     * Registers a top-level widget.
     * <p>
     * The widget is attached on the render thread. The method can be called from any thread.
     *
     * @param widget widget to register
     * @param <T>    concrete widget type
     * @return the registered widget
     * @throws NullPointerException if {@code widget} is null
     */
    public static <T extends Widget> T add(T widget) {
        Objects.requireNonNull(widget, "widget");
        run(() -> manager().add(widget));
        return widget;
    }

    /**
     * Removes a top-level widget.
     * <p>
     * The widget is detached on the render thread. The method can be called from any thread.
     *
     * @param widget widget to remove
     * @throws NullPointerException if {@code widget} is null
     */
    public static void remove(Widget widget) {
        Objects.requireNonNull(widget, "widget");
        run(() -> manager().remove(widget));
    }

    /**
     * Replaces the font used by widgets without an explicit font.
     *
     * @param font default font
     * @throws NullPointerException if {@code font} is null
     */
    public static void setDefaultFont(Font font) {
        Objects.requireNonNull(font, "font");
        run(() -> manager().setDefaultFont(font));
    }

    /**
     * Replaces the theme used by attached widgets.
     *
     * @param theme new theme
     * @throws NullPointerException if {@code theme} is null
     */
    public static void setTheme(Theme theme) {
        Objects.requireNonNull(theme, "theme");
        run(() -> manager().setTheme(theme));
    }

    /**
     * Rasterizes a font on the render thread and passes it to a callback.
     * <p>
     * The callback runs on the render thread, so the font can be assigned to widgets immediately.
     *
     * @param data      TrueType or OpenType font data
     * @param pixelSize requested font size in logical UI units
     * @param consumer  callback that receives the created font
     * @throws NullPointerException if an argument is null
     */
    public static void createFont(FontData data, float pixelSize, Consumer<Font> consumer) {
        createFont(data, pixelSize, FontStyle.REGULAR, consumer);
    }

    /**
     * Rasterizes a styled font on the render thread and passes it to a callback.
     * <p>
     * The callback runs on the render thread, so the font can be assigned to widgets immediately.
     *
     * @param data      TrueType or OpenType font data
     * @param pixelSize requested font size in logical UI units
     * @param style     synthetic bold or italic style
     * @param consumer  callback that receives the created font
     * @throws NullPointerException if an argument is null
     */
    public static void createFont(FontData data, float pixelSize, FontStyle style, Consumer<Font> consumer) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(consumer, "consumer");
        run(() -> consumer.accept(manager().context().createFont(data, pixelSize, style)));
    }

    /**
     * Runs an action with exclusive access to the overlay.
     * <p>
     * Actions are queued and executed at the beginning of the next render-thread frame. This keeps
     * widget mutation out of update and draw callbacks while remaining safe from any thread.
     *
     * @param action action to execute
     * @throws NullPointerException if {@code action} is null
     */
    public static void run(Runnable action) {
        Objects.requireNonNull(action, "action");
        if (GameServer.server) {
            LOGGER.debug("Avrix UI is client-only; ignoring a scheduled operation on the server");
            return;
        }
        synchronized (LIFECYCLE) {
            if (LIFECYCLE.state() == State.CLOSED || LIFECYCLE.state() == State.FAILED) {
                return;
            }
            try {
                Scheduler.get().runNextFrame(TASK_OWNER, () -> runWhenReady(action));
            } catch (RejectedExecutionException exception) {
                LOGGER.debug("The scheduler is unavailable; ignoring an Avrix UI operation", exception);
            }
        }
    }

    private static void runWhenReady(Runnable action) {
        if (isReady()) {
            activateManager();
            action.run();
        } else if (LIFECYCLE.state() == State.WAITING) {
            // An earlier render task can replace or destroy the display during the same pass.
            run(action);
        }
    }

    /**
     * Returns the live widget manager.
     * <p>
     * The manager is single-threaded. Call this method only on the render thread; use
     * {@link #run(Runnable)} to reach it from any other thread.
     *
     * @return the active widget manager
     * @throws IllegalStateException if called outside the render thread or before initialization
     */
    public static WidgetManager manager() {
        if (!isRenderThread()) {
            throw new IllegalStateException("Use AvrixUi.run to access the widget manager from the game thread.");
        }
        if (!isReady()) {
            throw new IllegalStateException("Avrix UI is not available.");
        }
        activateManager();
        return manager;
    }

    /**
     * Returns the shared LixUI context with theme, fonts, textures, animations and input state.
     * <p>
     * The context is single-threaded. Call this method only on the render thread; use
     * {@link #run(Runnable)} to reach it from any other thread.
     *
     * @return the active UI context
     * @throws IllegalStateException if called outside the render thread or before initialization
     */
    public static UiContext context() {
        return manager().context();
    }

    /**
     * Returns the drawing manager for raw primitives, text, images and transforms.
     * <p>
     * The renderer is single-threaded and is only valid while the overlay is drawing. Use a
     * {@link RawDrawWidget} to access it safely from the normal render pass.
     *
     * @return the active drawing manager
     * @throws IllegalStateException if called outside the render thread or before initialization
     */
    public static RenderManager renderer() {
        return manager().renderer();
    }

    /**
     * Returns the shared animator advanced once per overlay frame.
     * <p>
     * The animator is single-threaded. Call this method only on the render thread; use
     * {@link #run(Runnable)} to reach it from any other thread.
     *
     * @return the shared animator
     * @throws IllegalStateException if called outside the render thread or before initialization
     */
    public static Animator animator() {
        return manager().animator();
    }

    /**
     * Reports whether the overlay currently owns the pointer or blocks it with a modal.
     * <p>
     * The value describes the latest published pointer state and is safe to read from the game thread.
     *
     * @return true when the overlay requests pointer input
     */
    public static boolean blocksPointer() {
        return pointerBlocked;
    }

    /**
     * Reports whether a modal or an active editor reserves general keyboard input.
     * <p>
     * The value describes the latest published focus state and is safe to read from the game thread.
     *
     * @return true when game keyboard input should be suppressed
     */
    public static boolean isKeyboardCaptured() {
        return keyboardCaptured;
    }

    /**
     * Advances and draws the overlay for the current frame.
     * <p>
     * This method is called by the client rendering mixin on the render thread and must not be
     * invoked by plugins.
     */
    public static void frame() {
        if (!isReady() || !isRenderThread() || !managerAccessed) {
            return;
        }
        try {
            if (INPUT.hasEvents()) {
                finishInput();
            }
            if (manager != null && drawable) {
                manager.update(nextDeltaSeconds());
                if (!manager.widgets().isEmpty()) {
                    installInput();
                    if (manager != null) {
                        draw();
                    }
                } else {
                    stopIdleInput();
                }
            }
            publishInput();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (RuntimeException | Error exception) {
            fail("frame processing", exception);
        }
    }

    /**
     * Releases render resources before the game destroys its window.
     * <p>
     * This method is called by the client display mixin on the render thread and must not be
     * invoked by plugins.
     */
    public static void beforeDisplayRecreate() {
        recreate(Display.isCreated() && Display.getWindow() == window);
    }

    private static void recreate(boolean liveWindow) {
        var change = LIFECYCLE.unavailable(State.WAITING, OverlayAvailabilityReason.RECREATED);
        try {
            closeDisplay(liveWindow);
        } finally {
            OverlayLifecycle.publishAvailability(change);
        }
    }

    static void prepareFrame(long displayWindow) {
        if (displayWindow != window) {
            if (window != 0L) {
                LOGGER.warn("The display changed without a pre-destroy hook; abandoning its stale UI resources");
                recreate(false);
            }
            window = displayWindow;
        }
        if (LIFECYCLE.state() == State.CLOSED || LIFECYCLE.state() == State.FAILED) {
            return;
        }
        try {
            updateViewport();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (RuntimeException | Error exception) {
            fail("viewport setup", exception);
        }
    }

    private static void closeDisplay(boolean liveWindow) {
        closeInput(liveWindow);
        closeResources(liveWindow && (manager != null || backend != null) && hasCurrentContext());
        closePlatform(liveWindow);
        INPUT_ROUTER.reset();
        INPUT.clear();
        window = 0L;
        drawable = false;
        managerAccessed = false;
        lastFrameNanos = 0L;
        clearInputState();
    }

    private static void clearInputState() {
        pointerBlocked = false;
        gameHoverBlocked = false;
        keyboardCaptured = false;
    }

    private static boolean hasCurrentContext() {
        return window != 0L && GLFW.glfwGetCurrentContext() == window;
    }

    /**
     * Permanently closes the overlay and releases render resources before the render loop exits.
     * Called by the client render-loop mixin while its context is still current.
     */
    public static void shutdown() {
        stop(State.CLOSED, OverlayAvailabilityReason.SHUTDOWN);
    }

    private static void stop(State next, OverlayAvailabilityReason reason) {
        OverlayLifecycle.Availability change;
        synchronized (LIFECYCLE) {
            if (LIFECYCLE.state() == State.CLOSED || LIFECYCLE.state() == next) {
                return;
            }
            change = LIFECYCLE.unavailable(next, reason);
            Scheduler.get().cancelAll(TASK_OWNER);
        }
        try {
            if (next == State.CLOSED) {
                closeDisplay(Display.isCreated() && Display.getWindow() == window);
            } else {
                closeResources(hasCurrentContext());
                closePlatform(true);
                clearInputState();
                stopIdleInput();
            }
        } finally {
            OverlayLifecycle.publishAvailability(change);
        }
    }

    private static boolean initialize() {
        if (!hasCurrentContext()) {
            return false;
        }
        try {
            backend = new OpenGlLayer();
            manager = new WidgetManager(INPUT, backend, PLATFORM);
            return true;
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (RuntimeException | Error exception) {
            fail("initialization", exception);
            return false;
        }
    }

    private static void activateManager() {
        if (!managerAccessed) {
            managerAccessed = true;
            loadDefaultFont(manager);
        }
    }

    private static void loadDefaultFont(WidgetManager widgetManager) {
        try {
            Optional<FontData> fontData = SystemFonts.findDefault();
            if (fontData.isEmpty()) {
                LOGGER.warn("No system TrueType font was found; widgets need an explicit font");
                return;
            }
            widgetManager.setDefaultFont(widgetManager.context().createFont(fontData.get(), DEFAULT_FONT_SIZE));
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (RuntimeException | Error exception) {
            LOGGER.warn("Failed to create the default LixUI font", exception);
        }
    }

    private static void installInput() {
        if (inputAdapter != null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            DoubleBuffer x = stack.mallocDouble(1);
            DoubleBuffer y = stack.mallocDouble(1);
            GLFW.glfwGetCursorPos(window, x, y);
            INPUT.focusChanged(isWindowFocused());
            INPUT.pointerMoved((float) x.get(0), (float) y.get(0));
        }
        for (int button = GLFW.GLFW_MOUSE_BUTTON_1; button <= GLFW.GLFW_MOUSE_BUTTON_LAST; button++) {
            if (GLFW.glfwGetMouseButton(window, button) == GLFW.GLFW_PRESS) {
                INPUT_ROUTER.rememberGameButton(button);
            }
        }
        inputAdapter = GlfwInput.install(window, INPUT);
        finishInput();
    }

    private static void stopIdleInput() {
        if (inputAdapter != null && !INPUT_ROUTER.keepsAdapter()) {
            closeInput(true);
            PLATFORM.restoreCursor();
            INPUT_ROUTER.reset();
            INPUT.clear();
        }
    }

    static void finishInput() {
        if (inputAdapter == null) {
            return;
        }
        try {
            INPUT_ROUTER.drain(INPUT, drawable ? manager : null, -1);
            INPUT_ROUTER.finishPoll();
            Throwable failure = INPUT_ROUTER.takeFailure();
            if (failure != null) {
                fail("input dispatch", failure);
            }
            if (manager == null || manager.widgets().isEmpty()) {
                stopIdleInput();
            }
            publishInput();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (RuntimeException | Error exception) {
            fail("input dispatch", exception);
        }
    }

    static boolean routeInput(InputState source, int key) {
        if (source != INPUT || inputAdapter == null || !isRenderThread()) {
            return false;
        }
        WidgetManager activeManager = drawable ? manager : null;
        boolean consumed = INPUT_ROUTER.drain(INPUT, activeManager, key);
        keyboardCaptured = INPUT_ROUTER.hasFocus(activeManager);
        return consumed;
    }

    static void recordInputConsumption(WidgetManager source, InputEvent event, boolean consumed) {
        if (isRenderThread()) {
            INPUT_ROUTER.recordConsumption(source, event, consumed);
        }
    }

    static boolean ownsButton(int button) {
        return INPUT_ROUTER.ownsButton(button);
    }

    static boolean ownsKey(int key) {
        return INPUT_ROUTER.ownsKey(key);
    }

    static boolean blocksGameHover() {
        return gameHoverBlocked;
    }

    private static void publishInput() {
        WidgetManager activeManager = drawable ? manager : null;
        keyboardCaptured = INPUT_ROUTER.hasFocus(activeManager);
        pointerBlocked = INPUT_ROUTER.blocksPointer(activeManager);
        gameHoverBlocked = INPUT_ROUTER.blocksGameHover(pointerBlocked);
    }

    private static void updateViewport() {
        int logicalWidth = Display.getWidth();
        int logicalHeight = Display.getHeight();
        int framebufferWidth = Display.getFramebufferWidth();
        int framebufferHeight = Display.getFramebufferHeight();
        boolean valid = OverlayLifecycle.hasDrawableSize(framebufferWidth, framebufferHeight,
                logicalWidth, logicalHeight);
        if (!valid) {
            lastFrameNanos = 0L;
            setDrawable(false);
            return;
        }
        if (manager == null && !initialize()) {
            return;
        }
        WidgetManager activeManager = manager;
        Viewport changed = LIFECYCLE.applyViewport(activeManager, framebufferWidth, framebufferHeight,
                logicalWidth, logicalHeight);
        if (manager != activeManager) {
            return;
        }
        setDrawable(true);
        if (LIFECYCLE.state() == State.WAITING) {
            var change = LIFECYCLE.ready();
            if (change != null) {
                LOGGER.info("LixUI overlay initialized");
                OverlayLifecycle.publishAvailability(change);
            }
        } else {
            LIFECYCLE.publishResize(changed);
        }
    }

    private static void setDrawable(boolean valid) {
        boolean wasDrawable = drawable;
        drawable = valid;
        if (inputAdapter != null && wasDrawable != drawable) {
            // Cancel hover and captures while hidden; the window need not send a separate focus event.
            INPUT.focusChanged(drawable && isWindowFocused());
            INPUT_ROUTER.drain(INPUT, manager, -1);
        }
    }

    private static boolean isWindowFocused() {
        return GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE;
    }

    private static float nextDeltaSeconds() {
        long now = System.nanoTime();
        if (lastFrameNanos == 0L) {
            lastFrameNanos = now;
            return 0.0f;
        }
        float deltaSeconds = (now - lastFrameNanos) / 1_000_000_000.0f;
        lastFrameNanos = now;
        return Math.min(deltaSeconds, MAX_FRAME_SECONDS);
    }

    private static void draw() {
        int previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (previousDrawFramebuffer == 0) {
            manager.render();
            return;
        }
        try {
            // LixUI restores the read framebuffer and composites into the incoming draw framebuffer.
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            manager.render();
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
        }
    }

    private static void closeInput(boolean liveWindow) {
        GlfwInput adapter = inputAdapter;
        inputAdapter = null;
        if (adapter == null || !liveWindow) {
            return;
        }
        try {
            adapter.close();
        } catch (RuntimeException | Error exception) {
            LOGGER.warn("Failed to close the LixUI input adapter", exception);
        }
    }

    private static void closeResources(boolean currentContext) {
        WidgetManager currentManager = manager;
        OpenGlLayer currentBackend = backend;
        manager = null;
        backend = null;
        if (!currentContext) {
            if (currentManager != null || currentBackend != null) {
                LOGGER.warn("Cannot release the LixUI resources without their original OpenGL context");
            }
            return;
        }
        if (currentManager != null) {
            try {
                currentManager.close();
            } catch (RuntimeException | Error exception) {
                LOGGER.warn("Failed to close the LixUI widget manager", exception);
            }
        }
        if (currentBackend != null) {
            try {
                currentBackend.close();
            } catch (RuntimeException | Error exception) {
                LOGGER.warn("Failed to close the LixUI render backend", exception);
            }
        }
    }

    private static void fail(String stage, Throwable cause) {
        if (LIFECYCLE.state() == State.FAILED || LIFECYCLE.state() == State.CLOSED) {
            return;
        }
        LOGGER.error("LixUI overlay failed during {} and has been disabled for this display", stage, cause);
        stop(State.FAILED, OverlayAvailabilityReason.FAILED);
    }

    private static void closePlatform(boolean liveWindow) {
        try {
            PLATFORM.close(liveWindow);
        } catch (RuntimeException | Error exception) {
            LOGGER.warn("Failed to release the LixUI platform resources", exception);
        }
    }

    private static boolean isRenderThread() {
        return Thread.currentThread() == RenderThread.renderThread;
    }
}
