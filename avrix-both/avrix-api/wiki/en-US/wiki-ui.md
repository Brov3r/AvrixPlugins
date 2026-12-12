[Home](../wiki-language.md) > [Documentation](wiki-main.md) > UI API

# 🖥️ UI API

The `com.avrix.api.ui` package integrates [LixUI](https://github.com/Brov3r/LixUI) into the
Project Zomboid client. The overlay is drawn over the finished game frame and captures mouse and
keyboard input only while a widget is under the pointer or holds focus.

The API is client-only. Calls on a dedicated server are ignored.

---

### 🚀 Quick Start

Add a LixUI widget when your client plugin starts. This button updates its own caption when clicked:

```java
import com.avrix.api.ui.AvrixUi;
import com.lixui.widget.control.Button;

Button button = new Button("Show status");
button.setPosition(24, 24);
button.setSize(160, 36);
button.setOnAction(() -> button.setText("Connected"));
AvrixUi.add(button);
```

`AvrixUi.add(button)` can be called from any thread. Once the button is attached, change it from
the game thread with `AvrixUi.run(() -> button.setText("Reconnecting…"))`. Use
`AvrixUi.remove(button)` when it is no longer needed. A system font is loaded on first use; set
your own with `AvrixUi.setDefaultFont(font)`.

---

### 🧵 Threading

LixUI objects are single-threaded. Use the convenience methods or `AvrixUi.run(...)` from the game
thread:

```java
AvrixUi.run(() -> AvrixUi.manager().add(new Label("Status")));
```

`AvrixUi.run(...)` uses the shared render scheduler. An action can access `AvrixUi.manager()`
on its first scheduled frame. Work submitted from inside that action starts on a later frame.
`AvrixUi.manager()` returns the live `WidgetManager` on the render thread.
`AvrixUi.isReady()` reports whether the overlay has been initialized for the current display.
If the GLFW window is replaced, its widgets and GPU resources are discarded; recreate them for the new window.

---

### ♻️ Keep a HUD visible after a resize or window replacement

This status label sits at the upper right. Its text survives a window replacement, while the
label itself is rebuilt for the new overlay. Call `install()` from the plugin's initialization,
`setStatus("Reconnecting…")` from your game callback, and `uninstall()` when the plugin stops.

```java
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.ui.AvrixUi;
import com.avrix.api.ui.OverlayAvailabilityReason;
import com.lixui.render.Viewport;
import com.lixui.widget.control.Label;

public final class SessionHud {
    private static final float WIDTH = 180;
    private static final float MARGIN = 12;

    private volatile String status = "Connected";
    private Label label;

    public void install() {
        EventManager.register(this);
        if (AvrixUi.isReady()) {
            AvrixUi.run(this::show);
        }
    }

    public void setStatus(String text) {
        status = text;
        AvrixUi.run(() -> {
            if (label != null) {
                label.setText(status);
            }
        });
    }

    public void uninstall() {
        EventManager.unregister(this);
        AvrixUi.run(() -> {
            if (label != null) {
                AvrixUi.manager().remove(label);
                label = null;
            }
        });
    }

    @SubscribeEvent(AvrixEvents.OVERLAY_AVAILABILITY_CHANGED)
    void onAvailability(boolean available, OverlayAvailabilityReason reason, long generation) {
        if (available) {
            show();
        } else {
            label = null;
        }
    }

    @SubscribeEvent(AvrixEvents.OVERLAY_RESIZED)
    void onResize(long generation, Viewport viewport) {
        if (label != null) {
            dock(viewport.logicalWidth());
        }
    }

    private void show() {
        if (label != null) {
            return;
        }
        var manager = AvrixUi.manager();
        label = new Label(status);
        label.setAutoSize(false);
        label.setSize(WIDTH, 26);
        dock(manager.viewport().width());
        manager.add(label);
    }

    private void dock(float logicalWidth) {
        label.setPosition(Math.max(MARGIN, logicalWidth - WIDTH - MARGIN), MARGIN);
    }
}
```

Both events run synchronously on the render thread and are Java-only. Build the first label in the
availability handler: the manager already has its initial viewport when the event arrives. Every
ready overlay has a generation number starting at `1`; its resize and unavailability events carry
the same number. On loss, drop references to the generation's widgets and textures.

| What you see | What to check |
|---|---|
| A late listener gets no availability callback | Events aren't replayed. Register first, then use `isReady()` with an idempotent `AvrixUi.run(...)` fallback, as above. |
| There is no resize callback when the overlay first appears | Every generation gets its initial viewport before `INITIALIZED` or `RECREATED`. Use the manager's viewport to place the first widget. |
| Moving between monitors triggers a resize even though the window looks the same size | The framebuffer can change independently of the logical size. Use `logicalWidth()` and `logicalHeight()` for placement. |
| Minimizing or restoring to the same size produces no event | A zero size does not retire the manager or replace its last valid viewport. A different valid size on restore produces one resize. |
| The HUD disappears and does not return | Check the availability reason and the render log. After `RECREATED`, a new generation becomes ready when its manager and viewport are initialized successfully. `FAILED` disables the current display; `SHUTDOWN` is final. A failed startup has no ready generation to retire. |

---

### 🎛️ Widgets and Themes

All LixUI types are bundled with the API, including layouts, inputs, tables, dialogs and charts:

```java
VBox box = new VBox();
box.add(new Label("Settings"));
box.add(new Button("Apply"));
AvrixUi.add(box);
```

Use `AvrixUi.setTheme(theme)` to replace the theme for every attached widget. See the
[LixUI documentation](https://github.com/Brov3r/LixUI) for the full widget catalogue.

---

### 🎨 Raw Drawing, Fonts and Animations

`RawDrawWidget` exposes the full LixUI rendering surface: primitives, text, images, masks,
clipping and transforms. The callback runs on the render thread in viewport coordinates.

```java
RawDrawWidget canvas = new RawDrawWidget((renderer, frame) -> {
    renderer.fillRect(new Rect(24, 24, 240, 96), Paint.solid(Color.ofHex("#FF8000")));
    renderer.withTransform(Transform.rotation((float) frame.elapsedSeconds()), () -> {
        renderer.strokeCircle(new Point(160, 160), 48, 2, Paint.solid(Color.WHITE));
    });
    renderer.text(AvrixUi.context().defaultFont(), "LixUI", 32, 140, Color.WHITE);
});
AvrixUi.add(canvas);
```

Fonts are created on the render thread and can be assigned immediately:

```java
AvrixUi.createFont(fontData, 18f, font -> label.setFont(font));
```

Animations are driven by the shared animator, which advances once per overlay frame:

```java
AvrixUi.animator().animate(0f, 1f, 0.4f, Easing.EASE_OUT,
        value -> label.setTextColor(Color.WHITE.withAlpha(value)));
```

The same services are available on the render thread through `AvrixUi.manager()`,
`AvrixUi.context()`, `AvrixUi.renderer()` and `AvrixUi.animator()`.

---

### 🖱️ Input Capture

Each mouse button stays with the recipient of its press until release, even across the overlay's
edge. Wheel events reach the game only if no LixUI widget handles them. Click a focusable widget
or request focus from the render thread to give LixUI the keyboard. While it has focus, held game
keyboard bindings and native text entry are suppressed. A press handled by LixUI does not become
a game press when focus changes before release.
