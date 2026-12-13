package io.github.brov3r.chatx.ui;

import com.lixui.geometry.Rect;

/**
 * Preferred and last applied geometry of the ChatX window.
 * The preferred rectangle keeps the user's choice independent of the current viewport, while the
 * fitted rectangle is what the window can actually use without leaving the screen.
 */
final class WindowPlacement {
    static final float DEFAULT_WIDTH = 460;
    static final float DEFAULT_HEIGHT = 300;
    static final float DEFAULT_MARGIN = 24;

    private Rect preferred;
    private Rect applied = Rect.EMPTY;

    /**
     * Creates placement from the geometry stored in the settings.
     *
     * @param saved stored window rectangle, or an empty rectangle when nothing is stored
     */
    WindowPlacement(Rect saved) {
        preferred = saved == null ? Rect.EMPTY : saved;
    }

    /**
     * Returns the preferred geometry without viewport fitting.
     *
     * @return stored or last user-selected rectangle, or an empty rectangle before any placement
     */
    Rect preferred() {
        return preferred;
    }

    /**
     * Fits the preferred geometry to the viewport and records it as the last applied geometry.
     * An empty preferred rectangle is replaced by the default bottom-left window, and an empty
     * viewport is ignored.
     *
     * @param viewport       current UI viewport
     * @param minimumWidth   window minimum width
     * @param minimumHeight  window minimum height
     * @return geometry that fits the viewport, or an empty rectangle for an empty viewport
     */
    Rect fit(Rect viewport, float minimumWidth, float minimumHeight) {
        if (viewport.isEmpty()) {
            return Rect.EMPTY;
        }
        Rect source = preferred.isEmpty() ? defaultBounds(viewport) : preferred;
        applied = clamp(source, viewport, minimumWidth, minimumHeight);
        return applied;
    }

    /**
     * Records actual bounds as a user move or resize when they differ from the last applied geometry.
     * Bounds are compared with the last applied geometry per component: a changed component is taken
     * from the fitted rectangle, while an unchanged one keeps the stored preference, so a move along
     * one axis never discards the preferred size or offset on the other axes. A change rejected by the
     * viewport edge keeps the previous preference as well. The last applied geometry always reflects
     * the bounds that really fit the viewport.
     *
     * @param actual         actual window bounds
     * @param viewport       current viewport used to fit the actual bounds
     * @param minimumWidth   window minimum width
     * @param minimumHeight  window minimum height
     * @return true when the preferred geometry changed
     */
    boolean capture(Rect actual, Rect viewport, float minimumWidth, float minimumHeight) {
        if (applied.isEmpty() || actual == null || actual.isEmpty() || viewport.isEmpty()
                || actual.equals(applied)) {
            return false;
        }
        Rect fitted = clamp(actual, viewport, minimumWidth, minimumHeight);
        Rect base = preferred.isEmpty() ? applied : preferred;
        Rect next = new Rect(
                component(actual.x(), applied.x(), fitted.x(), base.x()),
                component(actual.y(), applied.y(), fitted.y(), base.y()),
                component(actual.width(), applied.width(), fitted.width(), base.width()),
                component(actual.height(), applied.height(), fitted.height(), base.height()));
        applied = fitted;
        if (next.equals(preferred)) {
            return false;
        }
        preferred = next;
        return true;
    }

    /**
     * Resolves one component of the geometry to remember after a user change.
     * A component changed and accepted by the viewport keeps the fitted value; an unchanged component,
     * or a change clamped back to the applied value, keeps the fallback preference.
     *
     * @param actual    actual component of the window bounds
     * @param applied   component of the last applied geometry
     * @param fitted    component of the actual bounds fitted to the viewport
     * @param fallback  preferred component, or the applied one when no preference is stored
     * @return component that should be remembered as preferred
     */
    private static float component(float actual, float applied, float fitted, float fallback) {
        boolean accepted = actual != applied && fitted != applied;
        return accepted ? fitted : fallback;
    }

    private static Rect defaultBounds(Rect viewport) {
        float width = Math.min(DEFAULT_WIDTH, viewport.width());
        float height = Math.min(DEFAULT_HEIGHT, viewport.height());
        float x = viewport.x() + DEFAULT_MARGIN;
        float y = viewport.y() + Math.max(DEFAULT_MARGIN,
                viewport.height() - DEFAULT_HEIGHT - DEFAULT_MARGIN);
        return new Rect(x, y, width, height);
    }

    private static Rect clamp(Rect source, Rect viewport, float minimumWidth, float minimumHeight) {
        float width = Math.clamp(source.width(), Math.min(minimumWidth, viewport.width()), viewport.width());
        float height = Math.clamp(source.height(), Math.min(minimumHeight, viewport.height()), viewport.height());
        float x = Math.clamp(source.x(), viewport.x(),
                Math.max(viewport.x(), viewport.right() - width));
        float y = Math.clamp(source.y(), viewport.y(),
                Math.max(viewport.y(), viewport.bottom() - height));
        return new Rect(x, y, width, height);
    }
}
