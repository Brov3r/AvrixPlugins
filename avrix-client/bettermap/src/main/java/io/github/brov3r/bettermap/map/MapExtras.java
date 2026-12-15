package io.github.brov3r.bettermap.map;

import com.lixui.graphics.Color;

/**
 * Shared colors for BetterMap extra overlays.
 */
final class MapExtras {
    private static final Color GENERAL_COLOR = Color.hex("#4C8BF5");
    private static final Color HOME_COLOR = Color.hex("#3FA66B");
    private static final Color SUPPLIES_COLOR = Color.hex("#D9A441");
    private static final Color DANGER_COLOR = Color.hex("#D9534F");
    private static final Color DEATH_COLOR = Color.hex("#7A3E9D");
    private static final Color PARKING_COLOR = Color.hex("#4BA3C7");

    private MapExtras() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Returns the display color for a pin category.
     *
     * @param category pin category, or null for the general color
     * @return color assigned to the category
     */
    static Color color(MapSession.Category category) {
        if (category == null) {
            return GENERAL_COLOR;
        }
        return switch (category) {
            case HOME -> HOME_COLOR;
            case SUPPLIES -> SUPPLIES_COLOR;
            case DANGER -> DANGER_COLOR;
            case DEATH -> DEATH_COLOR;
            case PARKING -> PARKING_COLOR;
            case GENERAL -> GENERAL_COLOR;
            default -> GENERAL_COLOR;
        };
    }
}
