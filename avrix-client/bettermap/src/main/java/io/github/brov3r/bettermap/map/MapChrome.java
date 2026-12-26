package io.github.brov3r.bettermap.map;

import static io.github.brov3r.bettermap.map.MapLocale.tr;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.geometry.Transform;
import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;
import com.lixui.render.RenderManager;
import com.lixui.text.Font;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immediate-mode HUD chrome for the BetterMap preview map.
 *
 * <p>The chrome draws the launch button in closed mode, the full editor HUD and the minimap
 * controls, and stores hit targets for the current frame so pointer events can be dispatched
 * to the topmost active control. Only card, tab, page and popup state persists between frames.</p>
 */
final class MapChrome {
    private static final Color PANEL = Color.hex("#202421").withAlpha(0.98f);
    private static final Color PANEL_DEEP = Color.hex("#151916");
    private static final Color BUTTON = Color.hex("#303631");
    private static final Color HOVER = Color.hex("#424940");
    private static final Color BORDER = Color.hex("#4A5149");
    private static final Color TEXT = Color.hex("#F6F4E9");
    private static final Color MUTED = Color.hex("#C0C7BD");
    private static final Color DIM = Color.hex("#9BA49A");
    private static final Color ACCENT = Color.hex("#F8C562");
    private static final Color INK = Color.hex("#262217");
    private static final Color SHADOW = Color.hex("#10120E").withAlpha(0.28f);
    private static final Color INPUT_BG = Color.hex("#121612");
    private static final Color FRAME = Color.hex("#242A25");
    private static final Color KNOWN_SWATCH = Color.hex("#9AA8B4").withAlpha(0.45f);

    private static final int STYLE_NORMAL = 0;
    private static final int STYLE_ACCENT = 1;
    private static final int POPUP_MAIN = 0;
    private static final int POPUP_GROUP = 1;
    private static final int POPUP_ADMIN = 2;
    private static final int TAB_LEGEND = 0;
    private static final int TAB_LAYERS = 1;
    private static final int TAB_PINS = 2;
    private static final int TAB_DRAW = 3;
    private static final int TAB_HISTORY = 4;
    private static final int TAB_ROUTE = 5;
    private static final String[] TABS = {
            "tab.legend", "tab.layers", "tab.pins", "tab.draw", "tab.history", "tab.route"
    };
    private static final String[] TAB_ICONS = {"book", "grid", "location", "pencil", "time", "flag"};
    private static final int PINS_VISIBLE = 5;
    private static final int ROUTE_STOPS_VISIBLE = 3;
    private static final float PIN_FILTER_ROW = 26f;
    private static final float PIN_FILTER_GAP = 3f;
    private static final float ROUTE_STOP_ROW = 28f;

    private static final float MARGIN = 16f;
    private static final float CARD_WIDTH = 288f;
    private static final float LEGEND_ROW = 22f;
    private static final float LAYER_ROW = 30f;
    private static final float PIN_ROW = 28f;
    private static final float PAGER_ROW = 26f;

    private static final double ZOOM_IN = 1.25;
    private static final double ZOOM_OUT = 0.8;
    private static final double ROTATE_STEP = Math.toRadians(15.0);

    private final MapArt art;
    private String tooltip;
    private Rect tooltipAnchor;
    private boolean modal;
    private final List<Hot> hots = new ArrayList<>();
    private boolean collapsed = true;
    private boolean miniOptions;
    private MiniLayout.Toolbar miniToolbar;
    private Rect optionsArea = Rect.EMPTY;
    private float hoverX = Float.NaN;
    private float hoverY = Float.NaN;
    private int activeTab = TAB_LEGEND;
    private int pinsPage;
    private int routeStopsPage;
    private boolean clearHistoryArmed;
    private boolean popupOpen;
    private int popupPage = POPUP_MAIN;
    private boolean popupBringArmed;
    private String popupBringTarget;
    private boolean miniSetupOpen;
    private float popupX;
    private float popupY;
    private MapScene.Point popupPoint;
    private Rect popupRect;

    /**
     * Creates controls using the icon cache owned by the map widget.
     *
     * @param art context-bound map textures
     */
    MapChrome(MapArt art) {
        this.art = art;
    }

    /**
     * Clears the clickable regions recorded for the previous frame.
     */
    void invalidateHits() {
        hots.clear();
        miniToolbar = null;
        optionsArea = Rect.EMPTY;
    }

    void hover(float x, float y) {
        hoverX = x;
        hoverY = y;
    }

    boolean acceptsMiniPointer(MiniLayout.Box map, boolean round, float x, float y) {
        return map.acceptsPointer(x, y, round, miniToolbar != null)
                || miniToolbar != null && (miniToolbar.contains(x, y) || optionsArea.contains(x, y));
    }

    boolean repeatStep(float x, float y) {
        for (Hot hot : hots.reversed()) {
            if (hot.bounds().contains(x, y)) {
                if (hot.repeatable()) {
                    hot.action().run();
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Draws the active chrome layer for one frame and rebuilds the clickable regions.
     *
     * @param renderer renderer used to emit shapes and text for the current frame
     * @param font     font used for labels, or {@code null} to skip text drawing
     * @param view     map preview providing the current mode, session, and bounds
     */
    void draw(RenderManager renderer, Font font, MapPreview view) {
        if (renderer == null || view == null) {
            return;
        }
        hots.clear();
        tooltip = null;
        tooltipAnchor = null;
        modal = popupOpen || view.input() != null;
        MapPreview.Mode mode = view.mode();
        if (mode == null) {
            return;
        }
        if (mode != MapPreview.Mode.FULL) {
            clearHistoryArmed = false;
            miniSetupOpen = false;
        }
        if (mode != MapPreview.Mode.MINI) {
            miniOptions = false;
            miniToolbar = null;
            optionsArea = Rect.EMPTY;
        }
        if (view.input() != null) {
            closePopup();
        }
        if (mode == MapPreview.Mode.CLOSED) {
            closePopup();
            drawClosed(renderer, font, view);
            return;
        }
        MapSession session = view.session();
        if (session == null) {
            return;
        }
        if (mode == MapPreview.Mode.MINI) {
            drawMini(renderer, font, view, session);
        } else {
            drawFull(renderer, font, view, session);
        }
        if (!modal && !hit(hoverX, hoverY) && session.visible(MapSession.Layer.VEHICLES)) {
            vehicleHint(view, session, mode == MapPreview.Mode.MINI);
        }
        modal = false;
        if (popupOpen && popupPoint != null) {
            drawPopup(renderer, font, view, session);
        }
        if (view.input() != null) {
            drawInput(renderer, font, view);
        }
        drawTooltip(renderer, font, view.localBounds());
    }

    /**
     * Reports whether the given local point lies on an active control or panel of the last frame.
     *
     * @param x horizontal coordinate in the widget local space
     * @param y vertical coordinate in the widget local space
     * @return true when an active control or panel would consume the point
     */
    boolean hit(float x, float y) {
        for (Hot hot : hots) {
            if (hot.bounds().contains(x, y)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Dispatches a click to the topmost active control drawn in the last frame.
     *
     * <p>When the context popup is open, a click outside its bounds dismisses the popup and is
     * consumed without reaching underlying controls.</p>
     *
     * @param x horizontal coordinate in the widget local space
     * @param y vertical coordinate in the widget local space
     * @return true when the click was consumed by a control or by dismissing the popup
     */
    boolean click(float x, float y) {
        if (popupOpen && (popupRect == null || !popupRect.contains(x, y))) {
            closePopup();
            return true;
        }
        for (int i = hots.size() - 1; i >= 0; i--) {
            Hot hot = hots.get(i);
            if (hot.bounds().contains(x, y)) {
                hot.action().run();
                return true;
            }
        }
        return false;
    }

    /**
     * Opens the context popup for a world point at the given local screen position.
     *
     * <p>The popup does not change selection itself; it is meant to be called after the pointer
     * press has already bound the point to the current selection.</p>
     *
     * @param x     preferred horizontal anchor in widget local space
     * @param y     preferred vertical anchor in widget local space
     * @param point world point bound to the popup actions
     */
    void context(float x, float y, MapScene.Point point) {
        if (point == null) {
            return;
        }
        popupX = x;
        popupY = y;
        popupPoint = point;
        popupOpen = true;
        popupPage = POPUP_MAIN;
        popupBringArmed = false;
        popupBringTarget = null;
        popupRect = null;
    }

    /**
     * Closes the context popup if it is open.
     *
     * @return true when a popup was open before this call
     */
    boolean dismiss() {
        boolean wasOpen = popupOpen;
        closePopup();
        return wasOpen;
    }

    /**
     * Reports whether the context popup is currently open.
     *
     * @return true when the context popup is open
     */
    boolean popupOpen() {
        return this.popupOpen;
    }

    boolean closePanel(MapPreview view) {
        boolean open = !collapsed || miniSetupOpen || miniOptions;
        if (activeTab == TAB_DRAW) {
            view.finishDrawing();
        }
        collapsed = true;
        miniSetupOpen = false;
        miniOptions = false;
        clearHistoryArmed = false;
        return open;
    }

    private void drawClosed(RenderManager renderer, Font font, MapPreview view) {
        if (!view.preview()) {
            return;
        }
        Rect viewport = view.localBounds();
        String label = tr("preview.open");
        float width = Math.max(120f, textWidth(font, label) + 48f);
        float height = 28f;
        float x = viewport.right() - MARGIN - width;
        float y = viewport.y() + MARGIN;
        if (x < viewport.x() + MARGIN) {
            x = Math.max(viewport.x() + MARGIN, viewport.right() - MARGIN - width);
        }
        Rect launch = new Rect(x, y, width, height);
        button(renderer, font, launch, "map", label, STYLE_ACCENT, true,
                () -> view.show(MapPreview.Mode.FULL));
    }

    private void drawFull(RenderManager renderer, Font font, MapPreview view, MapSession session) {
        Rect viewport = view.localBounds();
        if (viewport.isEmpty()) {
            return;
        }
        float left = viewport.x() + MARGIN;
        float top = viewport.y() + MARGIN;
        float right = viewport.right() - MARGIN;
        float bottom = viewport.bottom() - MARGIN;
        float step = Math.min(40f, Math.max(28f, (viewport.height() - 150f) / 6f));
        float railY = top + 54f;
        float drawerX = left + step + 18f;
        float drawerW = Math.min(CARD_WIDTH, right - drawerX - step - 20f);

        boolean miniAllowed = view.miniAllowed();
        float commandWidth = miniAllowed ? 164f : 88f;
        Rect commands = new Rect(right - commandWidth, top, commandWidth, 44f);
        surface(renderer, commands);
        float x = commands.x() + 4f;
        iconButton(renderer, new Rect(x, top + 4f, 38f, 36f), "palette",
                tr("map.theme", themeName(session.theme())), false, session::cycleTheme);
        if (miniAllowed) {
            iconButton(renderer, new Rect(x + 38f, top + 4f, 38f, 36f), "settings", tr("mini.settings"),
                    miniSetupOpen, () -> {
                        boolean showSettings = !miniSetupOpen;
                        closePanel(view);
                        miniSetupOpen = showSettings;
                    });
            iconButton(renderer, new Rect(x + 76f, top + 4f, 38f, 36f), "map", tr("map.mini"),
                    false, () -> view.show(MapPreview.Mode.MINI));
        } else {
            miniSetupOpen = false;
        }
        divider(renderer, right - 44f, top + 11f, 1f, 22f);
        iconButton(renderer, new Rect(right - 40f, top + 4f, 36f, 36f), "multiplication", tr("map.close"),
                false, () -> view.show(MapPreview.Mode.CLOSED));

        float searchW = Math.min(drawerX - left + drawerW, commands.x() - left - 12f);
        Rect search = new Rect(left, top, Math.max(44f, searchW), 44f);
        surface(renderer, search);
        if (hovered(search)) {
            renderer.roundedRect(search, 11f, HOVER);
        }
        icon(renderer, "search", new Rect(left + 4f, top + 4f, 36f, 36f), ACCENT);
        if (searchW > 115f) {
            String prompt = fit(font, tr("map.search"), searchW - 84f);
            drawText(renderer, font, prompt, left + 42f, middle(search, font), TEXT);
            Rect key = new Rect(search.right() - 33f, top + 10f, 23f, 24f);
            renderer.roundedRect(key, 5f, BUTTON);
            centered(renderer, font, key, "F", MUTED);
        }
        addHot(search, view::beginSearch);

        Rect rail = new Rect(left, railY, step + 8f, step * TABS.length + 8f);
        surface(renderer, rail);
        for (int i = 0; i < TABS.length; i++) {
            int tab = i;
            Rect slot = new Rect(left + 4f, railY + 4f + step * i, step, step);
            iconButton(renderer, slot, TAB_ICONS[i], tr(TABS[i]), !collapsed && activeTab == tab, () -> {
                boolean hide = !collapsed && activeTab == tab;
                closePanel(view);
                activeTab = tab;
                collapsed = hide;
                if (!collapsed && tab == TAB_PINS) {
                    session.showLayer(MapSession.Layer.PINS);
                }
            });
        }
        drawRightStack(renderer, session, right, bottom, step);
        drawStatus(renderer, font, view, session, viewport);
        if (!popupOpen && view.input() == null) {
            drawSelection(renderer, font, view, session, viewport);
        }
        if (!collapsed) {
            drawCard(renderer, font, view, session, drawerX, railY, drawerW);
        }
        if (miniSetupOpen) {
            drawMiniSetup(renderer, font, view, viewport, commands);
        }
    }

    private void drawCard(RenderManager renderer, Font font, MapPreview view, MapSession session,
                          float x, float y, float width) {
        boolean floors = activeTab == TAB_LAYERS;
        boolean previewMaps = view.preview() && activeTab == TAB_LEGEND;
        float contentY = y + 52f + (floors ? 38f : 0f);
        List<MapSession.Pin> pins = activeTab == TAB_PINS ? filteredPins(session) : List.of();
        float contentH = tabContentHeight(font, pins.size(), session.stops().size());
        float totalH = contentY - y + contentH + 12f + (previewMaps ? 60f : 0f);
        Rect card = new Rect(x, y, width, totalH);
        surface(renderer, card);
        icon(renderer, TAB_ICONS[activeTab], new Rect(x + 8f, y + 6f, 32f, 32f), ACCENT);
        drawText(renderer, font, fit(font, tr(TABS[activeTab]), width - 86f), x + 44f,
                y + (44f - lineHeight(font)) / 2f, TEXT);
        iconButton(renderer, new Rect(card.right() - 38f, y + 6f, 32f, 32f), "multiplication",
                tr("map.closePanel"), false, () -> closePanel(view));
        divider(renderer, x + 12f, y + 43f, width - 24f, 1f);
        if (floors) {
            drawFloorRow(renderer, font, session, x + 12f, y + 52f, width - 24f, 28f);
        }
        if (previewMaps) {
            drawReadButtons(renderer, font, session, x + 12f, contentY + contentH + 8f, width - 24f);
        }
        float contentX = x + 12f;
        float contentW = width - 24f;
        switch (activeTab) {
            case TAB_LEGEND -> drawLegend(renderer, font, session, contentX, contentY, contentW);
            case TAB_LAYERS -> drawLayers(renderer, font, session, contentX, contentY, contentW);
            case TAB_PINS -> drawPins(renderer, font, view, session, pins, contentX, contentY, contentW);
            case TAB_DRAW -> drawDrawTab(renderer, font, session, contentX, contentY, contentW);
            case TAB_HISTORY -> drawHistoryTab(renderer, font, session, contentX, contentY, contentW);
            case TAB_ROUTE -> drawRouteTab(renderer, font, view, session, contentX, contentY, contentW);
            default -> throw new IllegalStateException("Unknown map panel " + activeTab);
        }
    }

    private void drawFloorRow(RenderManager renderer, Font font, MapSession session, float x, float y,
                              float width, float height) {
        iconButton(renderer, new Rect(x, y, height, height), "arrow-down", tr("floor.down"),
                false, () -> session.shiftFloor(-1));
        centered(renderer, font, new Rect(x + height, y, width - 2f * height - 90f, height),
                tr("floor.level", session.floor()), TEXT);
        iconButton(renderer, new Rect(x + width - 90f - height, y, height, height), "arrow-up",
                tr("floor.up"), false, () -> session.shiftFloor(1));
        button(renderer, font, new Rect(x + width - 84f, y, 84f, height), "target", tr("floor.auto"),
                session.automaticFloor() ? STYLE_ACCENT : STYLE_NORMAL, true, session::followFloor);
    }

    private void drawReadButtons(RenderManager renderer, Font font, MapSession session, float x, float y,
                                 float width) {
        boolean townRead = session.mapRead(false);
        boolean stashRead = session.mapRead(true);
        String townLabel = townRead ? tr("preview.townKnown") : tr("preview.town");
        String stashLabel = stashRead ? tr("preview.stashKnown") : tr("preview.stash");
        float buttonH = 24f;
        float gap = 4f;
        button(renderer, font, new Rect(x, y, width, buttonH), "town", townLabel,
                townRead ? STYLE_NORMAL : STYLE_ACCENT, true, () -> session.readMap(false));
        button(renderer, font, new Rect(x, y + buttonH + gap, width, buttonH), "chest", stashLabel,
                stashRead ? STYLE_NORMAL : STYLE_ACCENT, true, () -> session.readMap(true));
    }

    private List<MapSession.Pin> filteredPins(MapSession session) {
        List<MapSession.Pin> pins = session.pins();
        if (session.pinFilter() == null) {
            return pins;
        }
        return pins.stream().filter(pin -> pin.category() == session.pinFilter()).toList();
    }

    private float tabContentHeight(Font font, int pins, int stops) {
        float lineH = lineHeight(font);
        switch (activeTab) {
            case TAB_LEGEND:
                return ((MapScene.Kind.values().length + 1) / 2 + 1) * LEGEND_ROW;
            case TAB_LAYERS:
                return ((MapSession.Layer.values().length + 1) / 2) * LAYER_ROW;
            case TAB_PINS:
                int rows = pins == 0 ? 2 : Math.min(pins, PINS_VISIBLE);
                return pinFilterHeight() + rows * PIN_ROW + (pins > PINS_VISIBLE ? PAGER_ROW : 0f);
            case TAB_DRAW:
                return 3f * (24f + 6f) + lineH + 2f + lineH;
            case TAB_HISTORY:
                return lineH + 3f + lineH + 3f + lineH + 8f + 24f + 4f + 24f + 6f + lineH;
            case TAB_ROUTE:
                return lineH + 3f + lineH + 6f + lineH + 4f
                        + Math.clamp(stops, 1, ROUTE_STOPS_VISIBLE) * ROUTE_STOP_ROW + 4f + 24f + 4f + 24f;
            default:
                return 0f;
        }
    }

    private static float pinFilterHeight() {
        int rows = (MapSession.Category.values().length + 2) / 2;
        return rows * PIN_FILTER_ROW + (rows - 1) * PIN_FILTER_GAP + 6f;
    }

    private void drawLegend(RenderManager renderer, Font font, MapSession session, float x, float y,
                            float width) {
        MapPalette palette = MapPalette.of(session.theme());
        MapScene.Kind[] kinds = MapScene.Kind.values();
        float lineH = lineHeight(font);
        for (int i = 0; i < kinds.length; i++) {
            MapScene.Kind kind = kinds[i];
            float rowY = y + (i / 2) * LEGEND_ROW;
            float rowX = x + (i % 2) * width / 2f;
            Rect swatch = new Rect(rowX, rowY + (LEGEND_ROW - 11f) / 2f, 11f, 11f);
            Color fill = palette.color(kind);
            if (fill != null) {
                renderer.fillRect(swatch, Paint.solid(fill));
            }
            renderer.strokeRect(swatch, 1f, Paint.solid(BORDER));
            drawText(renderer, font, fit(font, kindName(kind), width / 2f - 22f), rowX + 18f,
                    rowY + (LEGEND_ROW - lineH) / 2f, TEXT);
        }
        float knownY = y + ((kinds.length + 1) / 2) * LEGEND_ROW;
        Rect knownSwatch = new Rect(x, knownY + (LEGEND_ROW - 11f) / 2f, 11f, 11f);
        renderer.fillRect(knownSwatch, Paint.solid(KNOWN_SWATCH));
        renderer.strokeRect(knownSwatch, 1f, Paint.solid(BORDER));
        drawText(renderer, font, tr("legend.known"), x + 18f,
                knownY + (LEGEND_ROW - lineH) / 2f, MUTED);
    }

    private void drawLayers(RenderManager renderer, Font font, MapSession session, float x, float y,
                            float width) {
        MapSession.Layer[] layers = MapSession.Layer.values();
        float lineH = lineHeight(font);
        for (int i = 0; i < layers.length; i++) {
            MapSession.Layer layer = layers[i];
            float rowY = y + (i / 2) * LAYER_ROW;
            float rowX = x + (i % 2) * (width / 2f + 2f);
            Rect row = new Rect(rowX, rowY, width / 2f - 2f, LAYER_ROW - 2f);
            addHot(row, () -> session.toggle(layer));
            if (hovered(row)) {
                renderer.roundedRect(row, 4f, HOVER);
            }
            boolean visible = session.visible(layer);
            Rect track = new Rect(rowX, rowY + (LAYER_ROW - 2f - 12f) / 2f, 22f, 12f);
            if (visible) {
                renderer.roundedRect(track, 6f, ACCENT);
            } else {
                renderer.roundedRect(track, 6f, BUTTON);
                renderer.strokeRoundedRect(track, 6f, 1f, Paint.solid(BORDER));
            }
            float knobX = visible ? track.right() - 6f : track.x() + 6f;
            Point knob = new Point(knobX, track.y() + 6f);
            renderer.fillCircle(knob, 4f, Paint.solid(visible ? INK : MUTED));
            drawText(renderer, font, fit(font, layerName(layer), row.width() - 28f), rowX + 28f,
                    rowY + (LAYER_ROW - 2f - lineH) / 2f, visible ? TEXT : MUTED);
        }
    }

    private void drawPins(RenderManager renderer, Font font, MapPreview view, MapSession session,
                          List<MapSession.Pin> pins, float x, float y, float width) {
        MapSession.Category[] categories = MapSession.Category.values();
        int filterCount = categories.length + 1;
        int filterCols = 2;
        float colW = (width - PIN_FILTER_GAP) / 2f;
        for (int i = 0; i < filterCount; i++) {
            MapSession.Category category = i == 0 ? null : categories[i - 1];
            int col = i % filterCols;
            int row = i / filterCols;
            Rect rect = new Rect(x + col * (colW + PIN_FILTER_GAP),
                    y + row * (PIN_FILTER_ROW + PIN_FILTER_GAP), colW, PIN_FILTER_ROW);
            String label = category == null ? tr("pin.all") : categoryName(category);
            boolean selected = category == session.pinFilter();
            int style = selected ? STYLE_ACCENT : STYLE_NORMAL;
            button(renderer, font, rect, categoryIcon(category), label, style, true, () -> {
                session.pinFilter(category);
                pinsPage = 0;
            });
        }
        float listY = y + pinFilterHeight();

        float lineH = lineHeight(font);
        if (pins.isEmpty()) {
            String empty = session.pins().isEmpty() ? tr("pin.empty") : tr("pin.noCategory");
            drawText(renderer, font, fit(font, empty, width), x, listY + (PIN_ROW - lineH) / 2f, MUTED);
            drawText(renderer, font, fit(font, tr("pin.hint"), width), x,
                    listY + PIN_ROW + (PIN_ROW - lineH) / 2f, DIM);
            return;
        }
        int pages = Math.max(1, (pins.size() + PINS_VISIBLE - 1) / PINS_VISIBLE);
        if (pinsPage < 0) {
            pinsPage = 0;
        }
        if (pinsPage >= pages) {
            pinsPage = pages - 1;
        }
        MapScene.Point target = view.target();
        float categoryW = 24f;
        float removeW = 22f;
        for (int slot = 0; slot < PINS_VISIBLE; slot++) {
            int index = pinsPage * PINS_VISIBLE + slot;
            if (index >= pins.size()) {
                break;
            }
            MapSession.Pin pin = pins.get(index);
            MapScene.Point point = pin.point();
            float rowY = listY + slot * PIN_ROW;
            Rect row = new Rect(x, rowY, width, PIN_ROW - 2f);
            if (hovered(row)) {
                renderer.roundedRect(row, 5f, HOVER);
            }
            addHot(row, () -> {
                if (point != null) {
                    session.camera(false).center(point.x(), point.y());
                    view.select(point);
                }
            });
            Rect categoryRect = new Rect(x, rowY + (PIN_ROW - 2f - 18f) / 2f, categoryW, 18f);
            categoryButton(renderer, categoryRect, pin, session);
            boolean selected = point != null && point.equals(target);
            String name = session.pinLabel(pin);
            float nameX = x + categoryW + 4f;
            float nameW = width - categoryW - 4f - removeW - 4f;
            String fitted = fit(font, name, nameW);
            drawText(renderer, font, fitted, nameX, rowY + (PIN_ROW - 2f - lineH) / 2f,
                    selected ? ACCENT : TEXT);
            Rect remove = new Rect(x + width - removeW, rowY + 1f, removeW, PIN_ROW - 4f);
            iconButton(renderer, remove, "trash", tr("pin.remove"), false, () -> session.removePin(pin));
        }

        if (pages == 1) {
            return;
        }
        float pagerY = listY + PINS_VISIBLE * PIN_ROW;
        float pagerH = PAGER_ROW - 4f;
        boolean canPrev = pinsPage > 0;
        boolean canNext = pinsPage < pages - 1;
        button(renderer, font, new Rect(x, pagerY, 26f, pagerH), "arrow-left", tr("page.previous"),
                STYLE_NORMAL, canPrev, () -> pinsPage = Math.max(0, pinsPage - 1));
        button(renderer, font, new Rect(x + width - 26f, pagerY, 26f, pagerH), "arrow-right", tr("page.next"),
                STYLE_NORMAL, canNext, () -> pinsPage = Math.min(pages - 1, pinsPage + 1));
        String pageText = (pinsPage + 1) + " / " + pages;
        float pageW = textWidth(font, pageText);
        drawText(renderer, font, pageText, x + (width - pageW) / 2f,
                pagerY + (pagerH - lineH) / 2f, MUTED);
    }

    private void categoryButton(RenderManager renderer, Rect rect, MapSession.Pin pin,
                                MapSession session) {
        MapSession.Category category = pin.category();
        icon(renderer, categoryIcon(category), rect, MapExtras.color(category));
        hint(rect, manualCategory(category) ? tr("pin.category") : categoryName(category));
        if (manualCategory(category)) {
            addHot(rect, () -> session.cycleCategory(pin));
        }
    }

    private void drawDrawTab(RenderManager renderer, Font font, MapSession session, float x, float y,
                             float width) {
        MapJournal journal = session.journal();
        MapJournal.Tool tool = journal.tool();
        float lineH = lineHeight(font);
        float rowH = 24f;
        float gap = 3f;
        float third = (width - 2f * gap) / 3f;
        MapJournal.Tool[] tools = {MapJournal.Tool.PAN, MapJournal.Tool.DRAW, MapJournal.Tool.RULER};
        String[] labels = {tr("draw.pan"), tr("draw.draw"), tr("draw.ruler")};
        String[] icons = {"cursor-move", "pencil", "ruler"};
        for (int i = 0; i < tools.length; i++) {
            MapJournal.Tool candidate = tools[i];
            Rect rect = new Rect(x + i * (third + gap), y, third, rowH);
            button(renderer, font, rect, icons[i], labels[i],
                    tool == candidate ? STYLE_ACCENT : STYLE_NORMAL,
                    true, () -> session.selectTool(candidate));
        }
        float cursorY = y + rowH + 6f;
        boolean visible = session.visible(MapSession.Layer.DRAWINGS);
        boolean hasInk = visible && !journal.strokes().isEmpty();
        boolean hasRuler = visible && !journal.ruler().isEmpty();
        String resetLabel = tr("draw.clear");
        float resetWidth = Math.min(width * 0.45f, textWidth(font, resetLabel) + 42f);
        String measurement = tr("draw.length", formatDistance(journal.measured()));
        drawText(renderer, font, fit(font, measurement, width - resetWidth - 4f), x,
                cursorY + (rowH - lineH) / 2f, MUTED);
        button(renderer, font, new Rect(x + width - resetWidth, cursorY, resetWidth, rowH), "restore",
                resetLabel, STYLE_NORMAL, hasRuler, journal::clearRuler);
        cursorY += rowH + 6f;
        float undoWidth = (width - 4f) * 0.42f;
        button(renderer, font, new Rect(x, cursorY, undoWidth, rowH), "undo", tr("draw.undo"),
                STYLE_NORMAL, tool == MapJournal.Tool.RULER ? hasRuler : hasInk, journal::undo);
        button(renderer, font, new Rect(x + undoWidth + 4f, cursorY, width - undoWidth - 4f, rowH), "trash",
                tr("draw.clearStrokes"), STYLE_NORMAL, hasInk, journal::clearStrokes);
        cursorY += rowH + 6f;
        String hint1;
        String hint2;
        if (tool == MapJournal.Tool.DRAW) {
            hint1 = tr("draw.hold");
            hint2 = tr("draw.undoHint");
        } else if (tool == MapJournal.Tool.RULER) {
            hint1 = tr("draw.click");
            hint2 = tr("draw.clearHint");
        } else {
            hint1 = tr("draw.drag");
            hint2 = tr("draw.tools");
        }
        drawText(renderer, font, fit(font, hint1, width), x, cursorY, MUTED);
        cursorY += lineH + 2f;
        drawText(renderer, font, fit(font, hint2, width), x, cursorY, DIM);
    }

    private void drawHistoryTab(RenderManager renderer, Font font, MapSession session, float x, float y,
                                float width) {
        MapJournal journal = session.journal();
        List<MapScene.Point> trail = journal.trail();
        int trailCount = trail == null ? 0 : trail.size();
        Map<MapScene.Point, Integer> heatmap = journal.heatmap();
        int heatCount = heatmap == null ? 0 : heatmap.size();
        float lineH = lineHeight(font);
        float rowH = 24f;
        float gap = 4f;
        float half = (width - gap) / 2f;
        float cursorY = y;
        drawText(renderer, font, tr("history.distance", formatDistance(journal.distance())), x, cursorY, TEXT);
        cursorY += lineH + 3f;
        drawText(renderer, font, tr("history.points", trailCount), x, cursorY, TEXT);
        cursorY += lineH + 3f;
        drawText(renderer, font, tr("history.cells", heatCount), x, cursorY, TEXT);
        cursorY += lineH + 8f;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "fire", tr("history.heat"),
                journal.heat() ? STYLE_ACCENT : STYLE_NORMAL, true, journal::toggleHeat);
        button(renderer, font, new Rect(x + half + gap, cursorY, half, rowH), "target", tr("history.tracking"),
                journal.tracking() ? STYLE_ACCENT : STYLE_NORMAL, true, journal::toggleTracking);
        cursorY += rowH + gap;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "branch", tr("history.trail"),
                session.visible(MapSession.Layer.TRAIL) ? STYLE_ACCENT : STYLE_NORMAL, true,
                () -> session.toggle(MapSession.Layer.TRAIL));
        button(renderer, font, new Rect(x + half + gap, cursorY, half, rowH),
                "trash", clearHistoryArmed ? tr("history.confirm") : tr("history.clear"),
                clearHistoryArmed ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                    if (!clearHistoryArmed) {
                        clearHistoryArmed = true;
                        return;
                    }
                    clearHistoryArmed = false;
                    journal.clearTrail();
                });
        cursorY += rowH + 6f;
        String hint = clearHistoryArmed
                ? tr("history.again")
                : tr("history.reset");
        drawText(renderer, font, fit(font, hint, width), x, cursorY,
                clearHistoryArmed ? ACCENT : MUTED);
    }

    private void drawRouteTab(RenderManager renderer, Font font, MapPreview view, MapSession session,
                              float x, float y, float width) {
        List<MapScene.Point> route = session.route();
        boolean hasRoute = route != null && !route.isEmpty();
        List<MapScene.Point> stops = session.stops();
        if (stops == null) {
            stops = List.of();
        }
        float lineH = lineHeight(font);
        float rowH = 24f;
        float gap = 4f;
        float half = (width - gap) / 2f;
        float cursorY = y;
        if (hasRoute) {
            drawText(renderer, font, tr("route.total", formatDistance(session.routeDistance())), x,
                    cursorY, TEXT);
        } else {
            drawText(renderer, font, tr("route.empty"), x, cursorY, MUTED);
        }
        cursorY += lineH + 3f;
        if (hasRoute) {
            drawText(renderer, font, tr("route.remaining", formatDistance(session.remaining())), x,
                    cursorY, TEXT);
        } else {
            drawText(renderer, font, fit(font, tr("route.start"), width), x, cursorY, DIM);
        }
        cursorY += lineH + 6f;
        String stopsLabel = tr("route.stops", stops.size());
        int pages = Math.max(1, (stops.size() + ROUTE_STOPS_VISIBLE - 1) / ROUTE_STOPS_VISIBLE);
        if (routeStopsPage < 0) {
            routeStopsPage = 0;
        }
        if (routeStopsPage >= pages) {
            routeStopsPage = pages - 1;
        }
        drawText(renderer, font, stopsLabel, x, cursorY, TEXT);
        if (pages > 1) {
            float pagerH = 20f;
            float pagerY = cursorY - 1f;
            float arrowW = 22f;
            float nextX = x + width - arrowW;
            String pageText = (routeStopsPage + 1) + "/" + pages;
            float pageW = textWidth(font, pageText);
            float pageX = nextX - 4f - pageW;
            float prevX = pageX - 4f - arrowW;
            button(renderer, font, new Rect(prevX, pagerY, arrowW, pagerH), "arrow-left", tr("page.previous"),
                    STYLE_NORMAL, routeStopsPage > 0,
                    () -> routeStopsPage = Math.max(0, routeStopsPage - 1));
            drawText(renderer, font, pageText, pageX, cursorY, MUTED);
            button(renderer, font, new Rect(nextX, pagerY, arrowW, pagerH), "arrow-right", tr("page.next"),
                    STYLE_NORMAL, routeStopsPage < pages - 1,
                    () -> routeStopsPage = Math.min(pages - 1, routeStopsPage + 1));
        }
        cursorY += lineH + 4f;

        float guideButtonW = 78f;
        for (int slot = 0; slot < ROUTE_STOPS_VISIBLE; slot++) {
            float rowY = cursorY + slot * ROUTE_STOP_ROW;
            int index = routeStopsPage * ROUTE_STOPS_VISIBLE + slot;
            if (index < stops.size()) {
                MapScene.Point stop = stops.get(index);
                if (stop != null) {
                    float textW = width - guideButtonW - 4f;
                    drawText(renderer, font, fit(font, formatPoint(stop), textW), x,
                            rowY + (ROUTE_STOP_ROW - 2f - lineH) / 2f, TEXT);
                    Rect guide = new Rect(x + width - guideButtonW, rowY, guideButtonW,
                            ROUTE_STOP_ROW - 2f);
                    button(renderer, font, guide, "compass", tr("route.guide"), STYLE_NORMAL, true,
                            () -> view.guide(stop));
                }
            } else if (slot == 0 && stops.isEmpty()) {
                drawText(renderer, font, tr("route.noStops"), x, rowY + (ROUTE_STOP_ROW - 2f - lineH) / 2f,
                        DIM);
            }
        }
        cursorY += Math.clamp(stops.size(), 1, ROUTE_STOPS_VISIBLE) * ROUTE_STOP_ROW + 4f;
        MapScene.Point target = view.target();
        MapScene.Point guidePoint = target;
        if (guidePoint == null && !stops.isEmpty()) {
            guidePoint = stops.get(0);
        }
        MapScene.Point goal = guidePoint;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "compass", tr("route.guideTarget"), STYLE_NORMAL,
                goal != null, () -> view.guide(goal));
        button(renderer, font, new Rect(x + half + gap, cursorY, half, rowH), "invisible", tr("route.clearGuide"),
                STYLE_NORMAL, true, () -> view.guide(null));
        cursorY += rowH + gap;
        button(renderer, font, new Rect(x, cursorY, width, rowH), "trash", tr("route.clear"), STYLE_NORMAL,
                hasRoute || !stops.isEmpty(), () -> {
                    routeStopsPage = 0;
                    view.clearRoute();
                });
    }

    private void drawRightStack(RenderManager renderer, MapSession session, float right, float bottom,
                                float step) {
        MapCamera camera = session.camera(false);
        float x = right - step - 4f;
        float y = bottom - step * 6f - 18f;
        surface(renderer, new Rect(x - 4f, y - 4f, step + 8f, 6f * step + 22f));
        Rect north = new Rect(x, y, step, step);
        if (hovered(north)) {
            renderer.roundedRect(north, 7f, HOVER);
        }
        Transform rotation = Transform.rotation((float) (camera.angle() - Math.PI / 4.0)).around(north.center());
        renderer.withTransform(rotation, () -> icon(renderer, "compass", north, ACCENT));
        hint(north, tr("map.north", Math.round(Math.toDegrees(camera.angle()))));
        addHot(north, () -> camera.setAngle(0.0));
        iconButton(renderer, new Rect(x, y + step, step, step), "rotate-left", tr("map.left"),
                false, () -> camera.rotateAt(0.0, 0.0, -ROTATE_STEP));
        iconButton(renderer, new Rect(x, y + step * 2f, step, step), "rotate-right", tr("map.right"),
                false, () -> camera.rotateAt(0.0, 0.0, ROTATE_STEP));
        y += step * 3f + 7f;
        divider(renderer, x + 5f, y - 4f, step - 10f, 1f);
        iconButton(renderer, new Rect(x, y, step, step), "target", tr("map.player"),
                false, () -> session.recenter(false));
        y += step + 7f;
        divider(renderer, x + 5f, y - 4f, step - 10f, 1f);
        iconButton(renderer, new Rect(x, y, step, step), "plus", tr("map.zoomIn"),
                false, () -> camera.zoomAt(0.0, 0.0, ZOOM_IN));
        iconButton(renderer, new Rect(x, y + step, step, step), "minus", tr("map.zoomOut"),
                false, () -> camera.zoomAt(0.0, 0.0, ZOOM_OUT));
    }

    private void drawMiniSetup(RenderManager renderer, Font font, MapPreview view, Rect viewport,
                               Rect anchor) {
        MiniLayout layout = view.layoutMini();
        MiniLayout.State state = layout.state();
        float width = Math.min(278f, viewport.width() - 2f * MARGIN - 58f);
        float x = anchor.right() - width - 58f;
        float y = anchor.bottom() + 10f;
        Rect box = new Rect(x, y, width, 204f);
        surface(renderer, box);
        drawText(renderer, font, tr("mini.settings"), x + 14f, y + 22f - lineHeight(font) / 2f, TEXT);
        iconButton(renderer, new Rect(box.right() - 38f, y + 6f, 32f, 32f), "multiplication",
                tr("mini.close"), false, () -> miniSetupOpen = false);
        float half = (width - 30f) / 2f;
        x += 12f;
        y += 46f;
        float right = x + half + 6f;
        button(renderer, font, new Rect(x, y, half, 32f), "target", tr("mini.follow"),
                state.follow() ? STYLE_ACCENT : STYLE_NORMAL, true, layout::toggleFollow);
        button(renderer, font, new Rect(right, y, half, 32f), "compass", tr("mini.heading"),
                state.rotate() ? STYLE_ACCENT : STYLE_NORMAL, true, layout::toggleRotate);
        y += 38f;
        button(renderer, font, new Rect(x, y, half, 32f), "zoom-in", tr("mini.zoom"),
                state.autoZoom() ? STYLE_ACCENT : STYLE_NORMAL, true, layout::toggleAutoZoom);
        button(renderer, font, new Rect(right, y, half, 32f), state.round() ? "circle" : "square",
                state.round() ? tr("mini.round") : tr("mini.square"), STYLE_NORMAL, true, layout::toggleRound);
        y += 38f;
        button(renderer, font, new Rect(x, y, width - 24f, 32f), "restore", tr("mini.reset"),
                STYLE_NORMAL, true, layout::reset);
        drawText(renderer, font, fit(font, tr("mini.drag"), width - 24f), x, y + 44f, MUTED);
    }

    private void drawSelection(RenderManager renderer, Font font, MapPreview view, MapSession session,
                               Rect viewport) {
        MapScene.Point target = view.target();
        if (target == null) {
            return;
        }
        MapCamera camera = session.camera(false);
        float sx = viewport.center().x() + (float) camera.screenX(target.x(), target.y());
        float sy = viewport.center().y() + (float) camera.screenY(target.x(), target.y());
        if (!hit(sx, sy) && viewport.contains(sx, sy)) {
            targetRing(renderer, new Point(sx, sy), 16f);
        }
        String coords = formatPoint(target);
        float width = Math.min(viewport.width() - 156f, textWidth(font, coords) + 154f);
        float y = viewport.bottom() - MARGIN - 94f;
        Rect bar = new Rect(viewport.center().x() - width / 2f, y, width, 44f);
        surface(renderer, bar);
        drawText(renderer, font, fit(font, coords, width - 144f), bar.x() + 14f, middle(bar, font), TEXT);
        float x = bar.right() - 120f;
        Rect go = new Rect(x, y + 4f, 36f, 36f);
        if (session.canNavigate(target)) {
            iconButton(renderer, go, "sign", tr("route.shortcut"), true, view::navigate);
        } else {
            icon(renderer, "sign", go, DIM);
            hint(go, view.preview() ? tr("route.explore") : tr("route.window"));
        }
        iconButton(renderer, new Rect(x + 40f, y + 4f, 36f, 36f), "pushpin", tr("pin.add"),
                false, () -> view.beginPin(target));
        iconButton(renderer, new Rect(x + 80f, y + 4f, 36f, 36f), "multiplication", tr("map.deselect"),
                false, () -> view.select(null));
    }

    private static void targetRing(RenderManager renderer, Point center, float radius) {
        renderer.strokeCircle(center, radius, 4f, Paint.solid(PANEL_DEEP));
        renderer.strokeCircle(center, radius, 2f, Paint.solid(ACCENT));
    }

    private void drawStatus(RenderManager renderer, Font font, MapPreview view, MapSession session,
                            Rect viewport) {
        MapCamera camera = session.camera(false);
        MapScene.Point cursor = view.worldCursor();
        String coords = cursor == null || hit(hoverX, hoverY)
                ? String.format(Locale.ROOT, "X %.0f, Y %.0f", camera.x(), camera.y()) : formatPoint(cursor);
        float left = viewport.x() + MARGIN;
        float y = viewport.bottom() - MARGIN - 38f;
        float right = viewport.right() - MARGIN - 62f;
        if (!session.route().isEmpty()) {
            String distance = tr("route.left", formatDistance(session.remaining()));
            float width = textWidth(font, distance) + 86f;
            Rect route = new Rect(right - width, y, width, 38f);
            surface(renderer, route);
            icon(renderer, "flag", new Rect(route.x() + 5f, y + 3f, 32f, 32f), ACCENT);
            drawText(renderer, font, distance, route.x() + 40f, middle(route, font), TEXT);
            iconButton(renderer, new Rect(right - 35f, y + 3f, 32f, 32f), "multiplication",
                    tr("route.clear"), false, view::clearRoute);
            right = route.x() - 10f;
        }
        MapJournal.Tool tool = session.journal().tool();
        String message = view.message();
        if (message.isBlank() && tool != MapJournal.Tool.PAN) {
            message = tool == MapJournal.Tool.DRAW ? tr("draw.finish")
                    : tr("draw.finishRuler", formatDistance(session.journal().measured()));
        }
        if (!message.isBlank()) {
            String fitted = fit(font, message, right - left - 28f);
            float width = textWidth(font, fitted) + 28f;
            Rect notice = new Rect(Math.max(left, (left + right - width) / 2f), y, width, 38f);
            surface(renderer, notice);
            centered(renderer, font, notice, fitted, ACCENT);
            right = notice.x() - 10f;
        }
        float coordW = textWidth(font, coords) + 28f;
        if (right - left < coordW) {
            return;
        }
        boolean scaleVisible = right - left >= coordW + 106f;
        Rect status = new Rect(left, y, coordW + (scaleVisible ? 106f : 0f), 38f);
        surface(renderer, status);
        drawText(renderer, font, coords, left + 14f, middle(status, font), TEXT);
        if (hovered(status)) {
            hint(status, tr("map.zoom", String.format(Locale.ROOT, "%.2f", camera.scale())));
        }
        if (scaleVisible) {
            divider(renderer, left + coordW, y + 8f, 1f, 22f);
            double distance = camera.scaleBarDistance();
            float length = (float) (distance * camera.scale());
            float center = status.right() - 53f;
            String label = distance >= 1000 ? (int) (distance / 1000) + " " + tr("unit.km")
                    : (int) distance + " " + tr("unit.m");
            centered(renderer, font, new Rect(center - 44f, y + 2f, 88f, 22f), label, MUTED);
            renderer.fillRect(new Rect(center - length / 2f, y + 28f, length, 2f), Paint.solid(ACCENT));
            renderer.fillRect(new Rect(center - length / 2f, y + 24f, 2f, 6f), Paint.solid(ACCENT));
            renderer.fillRect(new Rect(center + length / 2f - 2f, y + 24f, 2f, 6f), Paint.solid(ACCENT));
        }
    }

    private void drawMini(RenderManager renderer, Font font, MapPreview view, MapSession session) {
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        Rect map = view.mapBounds();
        if (map == null || map.width() <= 0f || map.height() <= 0f) {
            return;
        }
        MapScene.Point target = view.target();
        if (target != null) {
            MapCamera camera = session.camera(true);
            float centerX = map.x() + map.width() / 2f;
            float centerY = map.y() + map.height() / 2f;
            float sx = centerX + (float) camera.screenX(target.x(), target.y());
            float sy = centerY + (float) camera.screenY(target.x(), target.y());
            boolean inside;
            if (view.round()) {
                float radius = Math.min(map.width(), map.height()) / 2f;
                float limit = radius - 14f;
                float dx = sx - centerX;
                float dy = sy - centerY;
                inside = limit > 0f && dx * dx + dy * dy <= limit * limit;
            } else {
                inside = sx >= map.x() + 14f && sx <= map.right() - 14f
                        && sy >= map.y() + 14f && sy <= map.bottom() - 14f;
            }
            if (inside) {
                targetRing(renderer, new Point(sx, sy), 12f);
            }
        }

        if (view.round()) {
            Point center = new Point(map.x() + map.width() / 2f, map.y() + map.height() / 2f);
            float radius = Math.min(map.width(), map.height()) / 2f;
            if (radius > 1f) {
                renderer.strokeCircle(center, radius - 0.75f, 1.5f, Paint.solid(FRAME));
            }
        } else {
            renderer.strokeRoundedRect(map, 4f, 1.5f, Paint.solid(FRAME));
        }

        MiniLayout.Box box = new MiniLayout.Box(map.x(), map.y(), map.width());
        boolean show = !modal && acceptsMiniPointer(box, view.round(), hoverX, hoverY);
        optionsArea = Rect.EMPTY;
        if (!show) {
            miniToolbar = null;
            miniOptions = false;
            return;
        }
        miniToolbar = box.toolbar(viewport.width());
        drawMiniHandles(renderer, view);
        drawMiniControls(renderer, view, map);
    }

    private void drawMiniHandles(RenderManager renderer, MapPreview view) {
        Rect move = view.miniMoveHandle();
        Rect resize = view.miniResizeHandle();
        renderer.roundedRect(move, 7f, hovered(move) ? HOVER : PANEL);
        renderer.roundedRect(resize, 7f, hovered(resize) ? HOVER : PANEL);
        icon(renderer, "cursor-move", move, TEXT);
        icon(renderer, "cursor-diagonal-resize", resize, TEXT);
        hint(move, tr("mini.move"));
        hint(resize, tr("mini.resize"));
    }

    private void drawMiniControls(RenderManager renderer, MapPreview view, Rect map) {
        MiniLayout layout = view.layoutMini();
        MiniLayout.State state = layout.state();
        float width = miniToolbar.width();
        float step = miniToolbar.step();
        float x = miniToolbar.x();
        float y = miniToolbar.y();
        addHot(new Rect(x, map.bottom(), width, y - map.bottom()), () -> { });
        surface(renderer, new Rect(x, y, width, step + 8f));
        x += 4f;
        y += 4f;
        if (view.fullAllowed()) {
            iconButton(renderer, new Rect(x, y, step, step), "expand", tr("mini.full"), false,
                    () -> view.show(MapPreview.Mode.FULL));
        } else {
            x -= step / 2f;
        }
        iconButton(renderer, new Rect(x + step, y, step, step), "minus", tr("map.zoomOut"), false,
                () -> view.zoomMini(ZOOM_OUT));
        iconButton(renderer, new Rect(x + 2f * step, y, step, step), "plus", tr("map.zoomIn"), false,
                () -> view.zoomMini(ZOOM_IN));
        iconButton(renderer, new Rect(x + 3f * step, y, step, step), "target", tr("mini.player"),
                state.follow(), layout::toggleFollow);
        iconButton(renderer, new Rect(x + 4f * step, y, step, step), "settings", tr("mini.settings"),
                miniOptions, () -> miniOptions = !miniOptions);
        iconButton(renderer, new Rect(x + 5f * step, y, step, step), "multiplication", tr("mini.hide"),
                false, () -> view.show(MapPreview.Mode.CLOSED));
        if (miniOptions) {
            float optionsX = map.x() > step + 24f ? map.x() - step - 12f : map.right() + 12f;
            float optionsY = map.bottom() - 3f * step - 4f;
            boolean beside = optionsX + step + 4f <= view.localBounds().right() && optionsY >= 4f;
            if (!beside) {
                optionsX = x + 3f * step;
                optionsY = y - step - 14f;
            }
            float dx = beside ? 0f : step;
            float dy = beside ? step : 0f;
            // Keep the path from the settings button to the side panel inside the widget.
            float left = Math.min(optionsX - 4f, miniToolbar.x());
            float right = Math.max(optionsX + step + 2f * dx + 4f, miniToolbar.x() + width);
            optionsArea = new Rect(left, optionsY - 4f, right - left, miniToolbar.bottom() - optionsY + 4f);
            surface(renderer, new Rect(optionsX - 4f, optionsY - 4f, step + 2f * dx + 8f, step + 2f * dy + 8f));
            iconButton(renderer, new Rect(optionsX, optionsY, step, step),
                    state.round() ? "square" : "circle", state.round() ? tr("mini.squareMap") : tr("mini.roundMap"),
                    false, layout::toggleRound);
            iconButton(renderer, new Rect(optionsX + dx, optionsY + dy, step, step), "compass",
                    tr("mini.heading"), state.rotate(), layout::toggleRotate);
            iconButton(renderer, new Rect(optionsX + 2f * dx, optionsY + 2f * dy, step, step), "zoom-in",
                    tr("mini.zoom"), state.autoZoom(), layout::toggleAutoZoom);
        }
    }

    private void drawPopup(RenderManager renderer, Font font, MapPreview view, MapSession session) {
        MapScene.Point point = popupPoint;
        if (point == null) {
            return;
        }
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        float lineH = lineHeight(font);
        String title = tr("menu.location");
        String coords = formatPoint(point);
        List<MapScene.Point> route = session.route();
        boolean hasRoute = route != null && !route.isEmpty();
        boolean known = session.known(point);
        boolean full = view.mode() == MapPreview.Mode.FULL;
        MapContext context = full ? session.detailsContext() : null;
        MapScene.Person nearest = context == null ? null
                : context.nearest(point, session.camera(false).scale());
        MapScene.Person playerTarget = null;
        if (nearest != null) {
            MapScene.Point targetPoint = nearest.point();
            if (!nearest.local() && targetPoint != null && session.known(targetPoint)
                    && session.visible(MapSession.Layer.PLAYERS)) {
                playerTarget = nearest;
            }
        }
        MapSession.Pin nearestPin = nearestPersonalPin(session, point);
        final MapSession.Pin sharePin = nearestPin;

        boolean permTeleport = allowed(context, MapContext.Action.TELEPORT);
        boolean permToPlayer = allowed(context, MapContext.Action.TO_PLAYER);
        boolean permBring = allowed(context, MapContext.Action.BRING);
        boolean permZones = allowed(context, MapContext.Action.ZONES);
        boolean permReveal = allowed(context, MapContext.Action.REVEAL_MAP);
        boolean permPingFaction = allowed(context, MapContext.Action.PING_FACTION);
        boolean permPingHouse = allowed(context, MapContext.Action.PING_HOUSE);
        boolean permShareFaction = allowed(context, MapContext.Action.SHARE_FACTION);
        boolean permShareHouse = allowed(context, MapContext.Action.SHARE_HOUSE);
        boolean hasGroupPerm = permPingFaction || permPingHouse || permShareFaction || permShareHouse;
        boolean hasAdminPerm = permTeleport || permToPlayer || permBring || permZones || permReveal;
        if (popupPage == POPUP_GROUP && !hasGroupPerm) {
            popupPage = POPUP_MAIN;
        }
        if (popupPage == POPUP_ADMIN && !hasAdminPerm) {
            popupPage = POPUP_MAIN;
        }

        List<PopupItem> items = new ArrayList<>();
        List<String> hints = new ArrayList<>();
        if (popupPage == POPUP_MAIN) {
            items.add(new PopupItem("target", tr("menu.center"), STYLE_NORMAL, true, () -> {
                closePopup();
                boolean mini = view.mode() == MapPreview.Mode.MINI;
                if (mini) {
                    MiniLayout layout = view.layoutMini();
                    MiniLayout.State state = layout.state();
                    if (state == null || state.follow()) {
                        layout.toggleFollow();
                        view.applyMini();
                    }
                }
                session.camera(mini).center(point.x(), point.y());
            }));
            items.add(new PopupItem("pushpin", tr("pin.add"), STYLE_NORMAL, true, () -> {
                closePopup();
                if (view.mode() == MapPreview.Mode.MINI && view.preview()) {
                    view.show(MapPreview.Mode.FULL);
                }
                view.beginPin(point);
            }));
            boolean canNavigate = session.canNavigate(point);
            items.add(new PopupItem("sign", tr("menu.navigate"), STYLE_ACCENT, canNavigate, () -> {
                closePopup();
                view.select(point);
                view.navigate();
            }));
            if (hasRoute) {
                items.add(new PopupItem("flag", tr("menu.stop"), STYLE_NORMAL, canNavigate, () -> {
                    closePopup();
                    view.appendStop(point);
                }));
            }
            if (hasGroupPerm) {
                items.add(new PopupItem("user-group", tr("menu.group"), STYLE_NORMAL, true, () -> {
                    popupPage = POPUP_GROUP;
                    popupBringArmed = false;
                    popupBringTarget = null;
                }));
            }
            if (hasAdminPerm) {
                items.add(new PopupItem("shield", tr("menu.admin"), STYLE_NORMAL, true, () -> {
                    popupPage = POPUP_ADMIN;
                    popupBringArmed = false;
                    popupBringTarget = null;
                }));
            }
        } else if (popupPage == POPUP_GROUP) {
            if (known && permPingFaction) {
                items.add(new PopupItem("message", tr("menu.pingFaction"), STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.action(new MapContext.Request(MapContext.Action.PING_FACTION, point, ""));
                }));
            }
            if (known && permPingHouse) {
                items.add(new PopupItem("message", tr("menu.pingHouse"), STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.action(new MapContext.Request(MapContext.Action.PING_HOUSE, point, ""));
                }));
            }
            if (!known && (permPingFaction || permPingHouse)) {
                hints.add(tr("menu.pingHint"));
            }
            if (sharePin != null) {
                final String pinName = sharePin.name() == null ? "" : sharePin.name();
                final MapScene.Point pinPoint = sharePin.point();
                if (permShareFaction) {
                    items.add(new PopupItem("share", tr("menu.shareFaction"), STYLE_NORMAL, true, () -> {
                        closePopup();
                        view.action(new MapContext.Request(MapContext.Action.SHARE_FACTION, pinPoint,
                                pinName));
                    }));
                }
                if (permShareHouse) {
                    items.add(new PopupItem("share", tr("menu.shareHouse"), STYLE_NORMAL, true, () -> {
                        closePopup();
                        view.action(new MapContext.Request(MapContext.Action.SHARE_HOUSE, pinPoint,
                                pinName));
                    }));
                }
            } else if (permShareFaction || permShareHouse) {
                hints.add(tr("menu.shareHint"));
            }
            items.add(new PopupItem("arrow-left", tr("menu.back"), STYLE_NORMAL, true, () -> {
                popupPage = POPUP_MAIN;
                popupBringArmed = false;
                popupBringTarget = null;
            }));
        } else {
            if (permTeleport) {
                items.add(adminItem(view, point, "location", tr("admin.teleport"), MapContext.Action.TELEPORT));
            }
            if (permZones) {
                items.add(adminItem(view, point, "grid", tr("admin.zones"), MapContext.Action.ZONES));
            }
            if (permReveal) {
                items.add(adminItem(view, point, "map", tr("admin.revealMap"), MapContext.Action.REVEAL_MAP));
                items.add(adminItem(view, point, "target", tr("admin.revealArea", MapReveal.RADIUS),
                        MapContext.Action.REVEAL_AREA));
                items.add(adminItem(view, point, "invisible", tr("admin.restoreFog"),
                        MapContext.Action.RESTORE_FOG));
            }
            if (permToPlayer || permBring) {
                final MapScene.Person target = playerTarget;
                if (target != null) {
                    final MapScene.Point targetPoint = target.point();
                    final String targetName = personName(target);
                    if (permToPlayer) {
                        items.add(new PopupItem("friends", tr("admin.toPlayer", targetName), STYLE_NORMAL, true, () -> {
                            closePopup();
                            view.action(new MapContext.Request(MapContext.Action.TO_PLAYER, targetPoint,
                                    targetName));
                        }));
                    }
                    if (permBring) {
                        boolean bringArmedForTarget = popupBringArmed
                                && targetName.equals(popupBringTarget);
                        final String bringLabel = bringArmedForTarget
                                ? tr("admin.confirm", targetName)
                                : tr("admin.bring", targetName);
                        items.add(new PopupItem("user-add", bringLabel, STYLE_NORMAL, true, () -> {
                            if (!(popupBringArmed && targetName.equals(popupBringTarget))) {
                                popupBringArmed = true;
                                popupBringTarget = targetName;
                                return;
                            }
                            popupBringArmed = false;
                            popupBringTarget = null;
                            closePopup();
                            view.action(new MapContext.Request(MapContext.Action.BRING, targetPoint,
                                    targetName));
                        }));
                        hints.add(tr("admin.hint"));
                    }
                } else {
                    hints.add(tr("admin.noPlayer"));
                }
            }
            items.add(new PopupItem("arrow-left", tr("menu.back"), STYLE_NORMAL, true, () -> {
                popupPage = POPUP_MAIN;
                popupBringArmed = false;
                popupBringTarget = null;
            }));
        }

        float contentW = Math.max(textWidth(font, coords), textWidth(font, title));
        for (PopupItem item : items) {
            contentW = Math.max(contentW, textWidth(font, item.label()) + 48f);
        }
        for (String hint : hints) {
            contentW = Math.max(contentW, textWidth(font, hint) + 4f);
        }
        contentW = Math.max(148f, Math.min(280f, contentW));
        float padding = 10f;
        float buttonH = 30f;
        float gap = 4f;
        float width = contentW + 2f * padding;
        float bodyH = padding + lineH + 2f + lineH + 8f;
        float buttonsH = items.isEmpty() ? 0f
                : items.size() * buttonH + (items.size() - 1) * gap;
        float hintsH = hints.isEmpty() ? 0f
                : 6f + hints.size() * lineH + (hints.size() - 1) * 2f;
        float height = bodyH + buttonsH + hintsH + padding;
        float x = clamp(popupX, viewport.x() + 4f, viewport.right() - 4f - width);
        float y = clamp(popupY, viewport.y() + 4f, viewport.bottom() - 4f - height);
        Rect rect = new Rect(x, y, width, height);
        popupRect = rect;
        addHot(rect, () -> { });
        panel(renderer, rect, 6f, PANEL_DEEP, ACCENT.withAlpha(0.65f));

        float textX = x + padding;
        float textY = y + padding;
        drawText(renderer, font, title, textX, textY, ACCENT);
        textY += lineH + 2f;
        drawText(renderer, font, coords, textX, textY, TEXT);
        textY += lineH + 8f;

        float buttonX = x + padding;
        float buttonW = width - 2f * padding;
        for (int i = 0; i < items.size(); i++) {
            PopupItem item = items.get(i);
            button(renderer, font, new Rect(buttonX, textY, buttonW, buttonH), item.icon(), item.label(),
                    item.style(), item.enabled(), item.action());
            textY += buttonH + (i < items.size() - 1 ? gap : 0f);
        }
        if (!hints.isEmpty()) {
            textY += 6f;
            for (int i = 0; i < hints.size(); i++) {
                drawText(renderer, font, fit(font, hints.get(i), buttonW), buttonX, textY, MUTED);
                textY += lineH + (i < hints.size() - 1 ? 2f : 0f);
            }
        }
    }

    private PopupItem adminItem(MapPreview view, MapScene.Point point, String icon, String label,
            MapContext.Action action) {
        return new PopupItem(icon, label, STYLE_NORMAL, true, () -> {
            closePopup();
            view.action(new MapContext.Request(action, point, ""));
        });
    }

    private void drawInput(RenderManager renderer, Font font, MapPreview view) {
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        renderer.fillRect(viewport, Paint.solid(Color.hex("#04090D").withAlpha(0.55f)));
        addHot(viewport, () -> { });

        String value = view.input();
        if (value == null) {
            value = "";
        }
        boolean naming = view.naming();
        String title = naming ? tr("input.name") : tr("input.search");
        String prompt = naming ? tr("input.auto") : tr("input.place");
        if (view.searchMiss()) {
            prompt = tr("input.none");
        }
        float actionH = 28f;
        float lineH = lineHeight(font);
        float padding = 14f;
        float width = Math.min(440f, Math.max(220f, viewport.width() - 32f));
        float fieldH = Math.max(28f, lineH + 12f);
        float height = padding + lineH + 6f + lineH + 8f + fieldH + 12f + actionH + padding;
        float x = viewport.x() + (viewport.width() - width) / 2f;
        float y = viewport.y() + Math.max(16f, viewport.height() * 0.24f);
        Rect rect = new Rect(x, y, width, height);
        addHot(rect, () -> { });
        panel(renderer, rect, 8f, PANEL_DEEP, BORDER);

        float textX = x + padding;
        float textY = y + padding;
        drawText(renderer, font, title, textX, textY, ACCENT);
        textY += lineH + 6f;
        drawText(renderer, font, fit(font, prompt, width - 2f * padding), textX, textY,
                view.searchMiss() ? ACCENT : MUTED);
        textY += lineH + 8f;
        Rect field = new Rect(textX, textY, width - 2f * padding, fieldH);
        panel(renderer, field, 5f, INPUT_BG, BORDER);
        String shown = value + "|";
        float maxTextW = field.width() - 16f;
        if (textWidth(font, shown) > maxTextW) {
            int start = 0;
            while (start < shown.length() - 1
                    && textWidth(font, shown.substring(start)) > maxTextW) {
                start = shown.offsetByCodePoints(start, 1);
            }
            shown = shown.substring(start);
        }
        drawText(renderer, font, shown, field.x() + 8f, field.y() + (field.height() - lineH) / 2f, TEXT);
        textY += fieldH + 12f;
        float half = (field.width() - 8f) / 2f;
        button(renderer, font, new Rect(textX, textY, half, actionH), "multiplication", tr("input.cancel"),
                STYLE_NORMAL, true, view::cancelEditing);
        button(renderer, font, new Rect(textX + half + 8f, textY, half, actionH),
                naming ? "tick" : "search", naming ? tr("input.save") : tr("input.go"), STYLE_ACCENT,
                naming || !value.isBlank(), view::commitInput);
    }

    private void surface(RenderManager renderer, Rect bounds) {
        addHot(bounds, () -> { });
        renderer.softShadow(bounds, 11f, 5f, SHADOW);
        panel(renderer, bounds, 11f, PANEL, BORDER);
    }

    private static void divider(RenderManager renderer, float x, float y, float width, float height) {
        renderer.fillRect(new Rect(x, y, width, height), Paint.solid(BORDER));
    }

    private static float middle(Rect rect, Font font) {
        return rect.center().y() - lineHeight(font) / 2f;
    }

    private static void centered(RenderManager renderer, Font font, Rect rect, String text, Color color) {
        drawText(renderer, font, text, rect.center().x() - textWidth(font, text) / 2f, middle(rect, font), color);
    }

    private boolean hovered(Rect rect) {
        return !modal && rect.contains(hoverX, hoverY);
    }

    private void vehicleHint(MapPreview view, MapSession session, boolean mini) {
        Rect map = view.mapBounds();
        float cx = map.x() + map.width() / 2f;
        float cy = map.y() + map.height() / 2f;
        if (!map.contains(hoverX, hoverY) || mini && view.round()
                && Math.hypot(hoverX - cx, hoverY - cy) > map.width() / 2f) {
            return;
        }
        MapCamera camera = session.camera(mini);
        double nearest = Double.MAX_VALUE;
        for (MapDetails.Vehicle car : session.detailsContext().details().vehicles()) {
            float x = cx + (float) camera.screenX(car.point().x(), car.point().y());
            float y = cy + (float) camera.screenY(car.point().x(), car.point().y());
            float r = (float) car.radius(mini) + 2f;
            double distance = Math.hypot(x - hoverX, y - hoverY);
            if (distance < r && distance < nearest && session.known(car.point())) {
                nearest = distance;
                hint(new Rect(x - r, y - r, 2 * r, 2 * r),
                        car.remembered() ? tr("vehicle.last", car.name()) : car.name());
            }
        }
    }

    private void hint(Rect rect, String text) {
        if (hovered(rect)) {
            tooltip = text;
            tooltipAnchor = rect;
        }
    }

    private void drawTooltip(RenderManager renderer, Font font, Rect viewport) {
        if (tooltip == null || tooltipAnchor == null) {
            return;
        }
        float width = textWidth(font, tooltip) + 22f;
        float height = lineHeight(font) + 14f;
        float x = tooltipAnchor.right() + 9f;
        if (x + width > viewport.right() - 6f) {
            x = tooltipAnchor.x() - width - 9f;
        }
        x = clamp(x, 6f, viewport.right() - width - 6f);
        float y = clamp(tooltipAnchor.center().y() - height / 2f, 6f, viewport.bottom() - height - 6f);
        Rect bounds = new Rect(x, y, width, height);
        panel(renderer, bounds, 7f, PANEL_DEEP, BORDER);
        centered(renderer, font, bounds, tooltip, TEXT);
    }

    private void icon(RenderManager renderer, String name, Rect slot, Color color) {
        float size = Math.min(28f, Math.min(slot.width(), slot.height()));
        Rect bounds = new Rect(slot.center().x() - size / 2f, slot.center().y() - size / 2f, size, size);
        art.icon(renderer, name, bounds, color);
    }

    private void iconButton(RenderManager renderer, Rect rect, String name, String description,
                            boolean active, Runnable action) {
        if ((active || hovered(rect)) && rect.width() > 2f && rect.height() > 2f) {
            Rect inset = new Rect(rect.x() + 1f, rect.y() + 1f, rect.width() - 2f, rect.height() - 2f);
            renderer.roundedRect(inset, 7f, active ? ACCENT : HOVER);
        }
        icon(renderer, name, rect, active ? INK : hovered(rect) ? ACCENT : TEXT);
        hint(rect, description);
        boolean repeatable = name.equals("plus") || name.equals("minus") || name.startsWith("rotate-")
                || name.equals("arrow-down") || name.equals("arrow-up");
        hots.add(new Hot(rect, action, repeatable));
    }

    private void button(RenderManager renderer, Font font, Rect rect, String name, String label,
                        int style, boolean enabled, Runnable action) {
        boolean active = enabled && style == STYLE_ACCENT;
        boolean hover = enabled && hovered(rect);
        Color tint = !enabled ? DIM : active ? INK : hover ? ACCENT : TEXT;
        renderer.roundedRect(rect, 6f, active ? ACCENT : hover ? HOVER : BUTTON);
        float size = Math.min(24f, Math.min(rect.height(), rect.width()));
        float inset = 6f;
        String fitted = fit(font, label, rect.width() - size - 2f * inset - 2f);
        boolean showLabel = !fitted.isEmpty() && !fitted.equals("...");
        if (showLabel) {
            float start = rect.x() + inset;
            icon(renderer, name, new Rect(start, rect.y(), size, rect.height()), tint);
            drawText(renderer, font, fitted, start + size + 2f, middle(rect, font), tint);
        } else {
            icon(renderer, name, rect, tint);
        }
        if (!showLabel || !label.equals(fitted)) {
            hint(rect, label);
        }
        if (enabled && action != null) {
            addHot(rect, action);
        }
    }

    private void addHot(Rect bounds, Runnable action) {
        hots.add(new Hot(bounds, action, false));
    }

    private void closePopup() {
        popupOpen = false;
        popupPoint = null;
        popupRect = null;
        popupPage = POPUP_MAIN;
        popupBringArmed = false;
        popupBringTarget = null;
    }

    private static void panel(RenderManager renderer, Rect rect, float radius, Color fill, Color border) {
        renderer.roundedRect(rect, radius, fill);
        renderer.strokeRoundedRect(rect, radius, 1f, Paint.solid(border));
    }

    private static void drawText(RenderManager renderer, Font font, String text, float x, float y,
                                 Color color) {
        if (font == null || text == null || text.isEmpty()) {
            return;
        }
        renderer.text(font, text, x, y, color);
    }

    private static float textWidth(Font font, String text) {
        if (text == null || text.isEmpty()) {
            return 0f;
        }
        if (font == null) {
            return text.length() * 6.5f;
        }
        return font.measure(text).width();
    }

    private static float lineHeight(Font font) {
        return font == null ? 14f : font.lineHeight();
    }

    private static String fit(Font font, String text, float maxWidth) {
        if (text == null || maxWidth <= 0f) {
            return "";
        }
        if (textWidth(font, text) <= maxWidth) {
            return text;
        }
        String suffix = "...";
        if (textWidth(font, suffix) >= maxWidth) {
            return "";
        }
        int low = 0;
        int high = text.codePointCount(0, text.length());
        while (low < high) {
            int middle = (low + high + 1) / 2;
            String candidate = text.substring(0, text.offsetByCodePoints(0, middle)) + suffix;
            if (textWidth(font, candidate) <= maxWidth) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return text.substring(0, text.offsetByCodePoints(0, low)) + suffix;
    }

    private static float clamp(float value, float min, float max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static String formatPoint(MapScene.Point point) {
        if (point == null) {
            return "-";
        }
        return String.format(Locale.ROOT, "X %.0f, Y %.0f", point.x(), point.y());
    }

    private static boolean allowed(MapContext context, MapContext.Action action) {
        return context != null && context.allowed(action);
    }

    private static String personName(MapScene.Person person) {
        if (person == null || person.name() == null) {
            return "";
        }
        return person.name();
    }

    private static MapSession.Pin nearestPersonalPin(MapSession session, MapScene.Point point) {
        if (session == null || point == null) {
            return null;
        }
        List<MapSession.Pin> pins = session.pins();
        if (pins == null || pins.isEmpty()) {
            return null;
        }
        MapCamera camera = session.camera(false);
        double px = camera.screenX(point.x(), point.y());
        double py = camera.screenY(point.x(), point.y());
        MapSession.Pin best = null;
        double bestDistance = 16.0 * 16.0;
        for (MapSession.Pin pin : pins) {
            if (pin == null || pin.point() == null) {
                continue;
            }
            if (automaticCategory(pin.category())) {
                continue;
            }
            if (!session.known(pin.point())) {
                continue;
            }
            double dx = camera.screenX(pin.point().x(), pin.point().y()) - px;
            double dy = camera.screenY(pin.point().x(), pin.point().y()) - py;
            double distance = dx * dx + dy * dy;
            if (distance <= bestDistance) {
                best = pin;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean automaticCategory(MapSession.Category category) {
        return category == MapSession.Category.DEATH || category == MapSession.Category.PARKING;
    }

    private static boolean manualCategory(MapSession.Category category) {
        return category != null && !automaticCategory(category);
    }

    private static String categoryName(MapSession.Category category) {
        if (category == null) {
            return tr("pin.all");
        }
        switch (category) {
            case GENERAL:
                return tr("pin.general");
            case HOME:
                return tr("pin.home");
            case SUPPLIES:
                return tr("pin.supplies");
            case DANGER:
                return tr("pin.danger");
            case DEATH:
                return tr("pin.death");
            case PARKING:
                return tr("pin.parking");
            default:
                return category.name();
        }
    }

    private static String categoryIcon(MapSession.Category category) {
        return switch (category) {
            case null -> "grid";
            case GENERAL -> "location";
            case HOME -> "house";
            case SUPPLIES -> "backpack";
            case DANGER -> "exclamation";
            case DEATH -> "skull";
            case PARKING -> "parking";
        };
    }

    private static String formatDistance(double meters) {
        double value = Double.isFinite(meters) && meters > 0.0 ? meters : 0.0;
        if (value >= 1000.0) {
            return String.format(Locale.ROOT, "%.2f %s", value / 1000.0, tr("unit.km"));
        }
        return String.format(Locale.ROOT, "%.1f %s", value, tr("unit.m"));
    }

    private static String themeName(MapSession.Theme theme) {
        if (theme == null) {
            return tr("map.unknown");
        }
        switch (theme) {
            case CLASSIC:
                return tr("theme.classic");
            case MODERN:
                return tr("theme.modern");
            case DARK:
                return tr("theme.dark");
            case MILITARY:
                return tr("theme.military");
            default:
                return theme.name();
        }
    }

    private static String kindName(MapScene.Kind kind) {
        if (kind == null) {
            return tr("map.unknown");
        }
        switch (kind) {
            case WATER:
                return tr("legend.water");
            case FOREST:
                return tr("legend.forest");
            case PARK:
                return tr("legend.park");
            case HOUSE:
                return tr("legend.house");
            case SHOP:
                return tr("legend.shop");
            case CIVIC:
                return tr("legend.civic");
            case INDUSTRY:
                return tr("legend.industry");
            case ROAD:
                return tr("legend.road");
            case HIGHWAY:
                return tr("legend.highway");
            case FOG:
                return tr("legend.fog");
            default:
                return kind.name();
        }
    }

    private static String layerName(MapSession.Layer layer) {
        if (layer == null) {
            return tr("map.unknown");
        }
        switch (layer) {
            case BUILDINGS:
                return tr("layer.buildings");
            case ROADS:
                return tr("layer.roads");
            case STREETS:
                return tr("layer.streets");
            case PLACES:
                return tr("layer.places");
            case PLAYERS:
                return tr("layer.players");
            case PINS:
                return tr("layer.pins");
            case ROUTE:
                return tr("tab.route");
            case DRAWINGS:
                return tr("layer.drawings");
            case TRAIL:
                return tr("history.trail");
            case HUD:
                return tr("layer.hud");
            case ROOMS:
                return tr("layer.rooms");
            case VEHICLES:
                return tr("layer.vehicles");
            case ZONES:
                return tr("layer.zones");
            case SYMBOLS:
                return tr("layer.symbols");
            case PINGS:
                return tr("layer.pings");
            case ZOMBIES:
                return tr("layer.zombies");
            case ANIMALS:
                return tr("layer.animals");
            default:
                return layer.name();
        }
    }

    private record Hot(Rect bounds, Runnable action, boolean repeatable) {
    }

    private record PopupItem(String icon, String label, int style, boolean enabled, Runnable action) {
    }
}
