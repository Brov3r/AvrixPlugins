package io.github.brov3r.bettermap.map;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.geometry.Transform;
import com.lixui.graphics.Color;
import com.lixui.render.ImageData;
import com.lixui.render.ImageStyle;
import com.lixui.render.RenderManager;
import com.lixui.render.Texture;
import com.lixui.widget.UiContext;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Owns shared LixUI icon references and tinted marker masks for the lifetime of one map widget.
 */
final class MapArt {
    private static final Rect UV = new Rect(0f, 0f, 1f, 1f);
    private final Map<String, Texture> icons = new HashMap<>();
    private final Map<MarkerMask, Texture> markers = new EnumMap<>(MarkerMask.class);
    private UiContext context;
    private int pixels;
    private boolean smoothed;
    private WorldFog fog;
    private Color fogColor;
    private Texture fogTexture;
    private Texture fading;
    private long fadeStart;

    void prepare(UiContext current) {
        int size = Math.max(16, Math.round(28f * current.density()));
        if (context != current || size != pixels || smoothed != current.iconSmoothing()) {
            release();
            context = current;
            pixels = size;
            smoothed = current.iconSmoothing();
        }
    }

    void release() {
        if (context != null) {
            try {
                context.releaseIcons(icons.values());
            } finally {
                icons.clear();
                markers.values().forEach(context::destroyTexture);
                markers.clear();
                clearFog();
                context = null;
            }
        }
    }

    private void clearFog() {
        if (fogTexture != null) {
            context.destroyTexture(fogTexture);
            fogTexture = null;
        }
        if (fading != null) {
            context.destroyTexture(fading);
            fading = null;
        }
        fog = null;
    }

    void fog(RenderManager renderer, WorldFog next, Color color) {
        if (fog != next || !color.equals(fogColor)) {
            boolean transition = fog != null && color.equals(fogColor) && fog.left() == next.left()
                    && fog.top() == next.top() && fog.right() == next.right() && fog.bottom() == next.bottom();
            FogMask previous = transition ? fog.mask() : null;
            clearFog();
            fog = next;
            fogColor = color;
            fogTexture = upload(next.mask(), null);
            if (previous != null) {
                fading = upload(next.mask(), previous);
                fadeStart = System.nanoTime();
            }
        }
        Rect bounds = new Rect(next.left(), next.top(), next.right() - next.left(), next.bottom() - next.top());
        renderer.image(fogTexture, bounds, 0f, UV, Color.WHITE);
        if (fading != null) {
            float t = (System.nanoTime() - fadeStart) / 300_000_000f;
            if (t >= 1f) {
                context.destroyTexture(fading);
                fading = null;
            } else {
                renderer.image(fading, bounds, 0f, UV, Color.WHITE.withAlpha(1f - t * t * (3f - 2f * t)));
            }
        }
    }

    private Texture upload(FogMask mask, FogMask previous) {
        byte[] pixels = new byte[mask.width() * mask.height() * 4];
        boolean visible = false;
        for (int i = 0, p = 0; p < pixels.length; i++, p += 4) {
            int shade = previous == null ? mask.opacity(i) : previous.opacity(i);
            int alpha = previous == null ? shade : mask.fadeOpacity(i, previous);
            visible |= alpha != 0;
            float blend = Math.max(0, shade - 128) / 127f;
            pixels[p] = (byte) Math.round(128 + (fogColor.r() * 255 - 128) * blend);
            pixels[p + 1] = (byte) Math.round(128 + (fogColor.g() * 255 - 128) * blend);
            pixels[p + 2] = (byte) Math.round(128 + (fogColor.b() * 255 - 128) * blend);
            pixels[p + 3] = (byte) alpha;
        }
        return previous != null && !visible ? null
                : context.createTexture(new ImageData(mask.width(), mask.height(), pixels));
    }

    void icon(RenderManager renderer, String name, Rect bounds, Color tint) {
        Texture texture = icons.computeIfAbsent(name, key -> context.acquireIcon(key + ".svg", pixels));
        renderer.icon(texture, bounds, ImageStyle.ICON, tint);
    }

    void disc(RenderManager renderer, Point center, float radius, Color tint) {
        marker(renderer, MarkerMask.DISC, center.x(), center.y(), radius * 32f / 15f, tint);
    }

    void arrow(RenderManager renderer, Point center, float angle, float side, Color edge, Color fill) {
        Transform rotation = Transform.translation(center.x(), center.y()).multiply(Transform.rotation(angle));
        renderer.withTransform(rotation, () -> {
            marker(renderer, MarkerMask.ARROW, 0f, 0f, side + 5f, edge);
            marker(renderer, MarkerMask.ARROW, 0f, 0f, side, fill);
        });
    }

    void car(RenderManager renderer, Point center, float angle, float side, Color edge, Color fill) {
        Transform rotation = Transform.translation(center.x(), center.y()).multiply(Transform.rotation(angle));
        renderer.withTransform(rotation, () -> {
            marker(renderer, MarkerMask.CAR, 0f, 0f, side + 4f, edge);
            marker(renderer, MarkerMask.CAR, 0f, 0f, side, fill);
        });
    }

    void marker(RenderManager renderer, MarkerMask mask, float x, float y, float side, Color tint) {
        Texture texture = markers.computeIfAbsent(mask, key -> {
            ImageData image = ImageData.fromBufferedImage(key.raster(pixels));
            image.whiten();
            return context.createTexture(image);
        });
        Rect bounds = new Rect(x - side / 2f, y - side / 2f, side, side);
        renderer.image(texture, bounds, 0f, UV, tint);
    }
}
