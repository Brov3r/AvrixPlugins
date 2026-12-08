package io.github.brov3r.chatx.ui.message;

import com.avrix.api.ui.AvrixUi;
import io.github.brov3r.chatx.settings.ChatFontSize;

import com.lixui.text.Font;
import com.lixui.text.FontData;
import com.lixui.text.FontStyle;
import com.lixui.text.SystemFonts;
import com.lixui.widget.UiContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Resolves and caches chat fonts for each LixUI context and selected size.
 */
final class ChatFonts {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatFonts.class);
    private static final int[] SYMBOL_CODEPOINTS = {0x266A};
    private static final List<String> SYMBOL_FAMILIES = List.of(
            "Arial", "DejaVu Sans", "Noto Sans Symbols", "Segoe UI Symbol");
    private static final Map<UiContext, Map<ChatFontSize, Font>> CACHE = new WeakHashMap<>();
    private static final Map<UiContext, Map<ChatFontSize, Font>> SYMBOL_CACHE = new WeakHashMap<>();

    private static FontData fontData;
    private static FontData symbolFontData;

    private ChatFonts() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Resolves the font for the selected chat size.
     *
     * @param context rendering context of the message row
     * @param size  requested chat size
     * @return font to assign, or null when the label is not attached
     */
    static Font resolve(UiContext context, ChatFontSize size) {
        if (context == null) {
            return null;
        }
        Map<ChatFontSize, Font> fonts = CACHE.computeIfAbsent(context,
                ignored -> new EnumMap<>(ChatFontSize.class));
        Font existing = fonts.get(size);
        if (existing != null) {
            return existing;
        }
        Font created;
        if (fontData == null) {
            fontData = SystemFonts.findDefault().orElse(null);
        }
        created = fontData == null ? context.defaultFont()
                : context.createFont(fontData, size.pixels());
        if (created != null) {
            fonts.put(size, created);
        }
        return created;
    }

    /**
     * Resolves a compact symbol font that contains the music note glyph used by chat images.
     *
     * @param context rendering context of the message row
     * @param size    requested chat size
     * @return font to assign, or null when the label is not attached
     */
    static Font resolveSymbol(UiContext context, ChatFontSize size) {
        if (context == null) {
            return null;
        }
        Map<ChatFontSize, Font> fonts = SYMBOL_CACHE.computeIfAbsent(context,
                ignored -> new EnumMap<>(ChatFontSize.class));
        Font existing = fonts.get(size);
        if (existing != null) {
            return existing;
        }
        if (symbolFontData == null) {
            for (String family : SYMBOL_FAMILIES) {
                var found = SystemFonts.find(family);
                if (found.isPresent()) {
                    symbolFontData = found.get();
                    break;
                }
            }
        }
        Font created = null;
        if (symbolFontData != null) {
            try {
                created = AvrixUi.renderer().createFont(symbolFontData, size.pixels(),
                        SYMBOL_CODEPOINTS, FontStyle.REGULAR);
            } catch (RuntimeException | LinkageError exception) {
                LOGGER.debug("Failed to create the chat symbol font", exception);
            }
        }
        if (created == null) {
            created = context.defaultFont();
        }
        if (created != null) {
            fonts.put(size, created);
        }
        return created;
    }
}
