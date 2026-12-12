[Главная](../wiki-language.md) > [Документация](wiki-main.md) > UI API

# 🖥️ UI API

Пакет `com.avrix.api.ui` интегрирует [LixUI](https://github.com/Brov3r/LixUI) в клиент Project
Zomboid. Оверлей рисуется поверх готового кадра игры и перехватывает мышь и клавиатуру только
тогда, когда указатель находится над виджетом или виджет имеет фокус.

API работает только на клиенте. На выделенном сервере вызовы игнорируются.

---

### 🚀 Быстрый старт

Добавьте виджет LixUI при запуске клиентского плагина. Эта кнопка меняет свою надпись при клике:

```java
import com.avrix.api.ui.AvrixUi;
import com.lixui.widget.control.Button;

Button button = new Button("Show status");
button.setPosition(24, 24);
button.setSize(160, 36);
button.setOnAction(() -> button.setText("Connected"));
AvrixUi.add(button);
```

`AvrixUi.add(button)` можно вызвать из любого потока. После добавления кнопки обновляйте её из
игрового потока через `AvrixUi.run(() -> button.setText("Reconnecting…"))`. Когда кнопка больше
не нужна, вызовите `AvrixUi.remove(button)`. Системный шрифт загружается при первом обращении;
свой шрифт можно задать через `AvrixUi.setDefaultFont(font)`.

---

### 🧵 Потоки

Объекты LixUI однопоточные. Используйте удобные методы или `AvrixUi.run(...)` из игрового потока:

```java
AvrixUi.run(() -> AvrixUi.manager().add(new Label("Status")));
```

`AvrixUi.run(...)` использует общий Scheduler рендера. Доступ к `AvrixUi.manager()` есть уже
при первом запуске задачи; работа, поставленная из самой задачи, начнётся на одном из следующих кадров.
`AvrixUi.manager()` возвращает активный `WidgetManager` в render-потоке.
`AvrixUi.isReady()` сообщает, инициализирован ли оверлей для текущего окна.
При замене GLFW-окна виджеты и ресурсы старого контекста сбрасываются; их нужно создать для нового окна.

---

### ♻️ HUD при изменении размера и пересоздании окна

Эта метка показывает состояние соединения в правом верхнем углу. При замене окна текст
сохраняется, а сама метка создаётся заново. Вызовите `install()` при инициализации плагина,
`setStatus("Reconnecting…")` из игрового callback и `uninstall()` при остановке плагина.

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

Оба события синхронные: они приходят в Java на render-потоке. Создавайте первую метку в
обработчике доступности — к этому моменту у менеджера уже есть начальный viewport. Номера
готовых поколений начинаются с `1`; события изменения размера и потери доступности несут номер
того же поколения. При потере доступности сбросьте ссылки на его виджеты и текстуры.

| Что происходит | Что проверить |
|---|---|
| Поздняя подписка не получила первое событие доступности | События не воспроизводятся задним числом. Сначала подпишитесь, затем проверьте `isReady()` и поставьте задачу через `AvrixUi.run(...)`, как в примере. Повторный вызов не должен создавать вторую метку. |
| При первом появлении оверлея нет события изменения размера | Начальный viewport применён до `INITIALIZED` или `RECREATED`. Первый виджет размещайте по viewport менеджера. |
| При переносе окна между мониторами пришёл resize, хотя его размер на экране тот же | Размер framebuffer может меняться независимо от логического размера. Для позиции используйте `logicalWidth()` и `logicalHeight()`. |
| При сворачивании или восстановлении в прежнем размере событий нет | Нулевой размер не закрывает менеджер и не заменяет последний действительный viewport. При восстановлении в другом размере придёт один resize. |
| HUD исчез и не возвращается | Проверьте причину доступности и журнал рендера. После `RECREATED` новое поколение станет доступно при успешной инициализации менеджера и viewport. `FAILED` отключает оверлей для текущего окна; `SHUTDOWN` окончателен. При неудачном старте готового поколения ещё не было. |

---

### 🎛️ Виджеты и темы

Все типы LixUI поставляются вместе с API: layout-контейнеры, поля ввода, таблицы, диалоги и
графики:

```java
VBox box = new VBox();
box.add(new Label("Settings"));
box.add(new Button("Apply"));
AvrixUi.add(box);
```

Метод `AvrixUi.setTheme(theme)` заменяет тему для всех прикреплённых виджетов. Полный каталог
виджетов описан в [документации LixUI](https://github.com/Brov3r/LixUI).

---

### 🎨 Сырая отрисовка, шрифты и анимации

`RawDrawWidget` даёт полный доступ к рендерингу LixUI: примитивы, текст, изображения, маски,
клиппинг и трансформации. Callback выполняется в render-потоке в координатах viewport.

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

Шрифты создаются в render-потоке и сразу передаются в callback:

```java
AvrixUi.createFont(fontData, 18f, font -> label.setFont(font));
```

Анимации обновляются общим аниматором раз в кадр оверлея:

```java
AvrixUi.animator().animate(0f, 1f, 0.4f, Easing.EASE_OUT,
        value -> label.setTextColor(Color.WHITE.withAlpha(value)));
```

Те же сервисы доступны в render-потоке через `AvrixUi.manager()`, `AvrixUi.context()`,
`AvrixUi.renderer()` и `AvrixUi.animator()`.

---

### 🖱️ Перехват ввода

Каждая кнопка мыши остаётся у получателя нажатия до отпускания, даже если указатель пересёк
границу оверлея. Прокрутка доходит до игры, если её не обработал виджет LixUI.
Фокус клавиатуры можно передать кликом по виджету или запросить в render-потоке. Пока фокус
у LixUI, игровые привязки клавиатуры и ввод в нативное поле подавляются. Нажатая в LixUI
клавиша не становится игровым нажатием, если фокус сменился до её отпускания.
