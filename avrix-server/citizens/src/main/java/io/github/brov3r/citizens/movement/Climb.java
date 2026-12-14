package io.github.brov3r.citizens.movement;

/**
 * Directed cardinal crossing over a fence or window between two adjacent grid cells.
 *
 * @param x source cell x coordinate
 * @param y source cell y coordinate
 * @param nx destination cell x coordinate
 * @param ny destination cell y coordinate
 * @param z vertical level shared by both cells
 * @param high whether the crossing requires the high crossing animation
 * @param window whether the crossing goes through a window
 */
public record Climb(int x, int y, int nx, int ny, int z, boolean high, boolean window) {

    /**
     * Creates a directed cardinal crossing and validates its geometry and crossing kind.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @param high whether the crossing requires the high crossing animation
     * @param window whether the crossing goes through a window
     * @throws IllegalArgumentException if the cells are not adjacent cardinal neighbors or when
     *         a high crossing is combined with a window crossing
     */
    public Climb {
        int dx = nx - x;
        int dy = ny - y;
        if (Math.abs(dx) + Math.abs(dy) != 1) {
            throw new IllegalArgumentException(
                    "Climb must cross a cardinal edge: (" + x + "," + y + ") -> (" + nx + "," + ny + ")");
        }
        if (high && window) {
            throw new IllegalArgumentException("Climb cannot be both high and through a window");
        }
    }

    /**
     * Creates a directed cardinal crossing that is not a window crossing.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @param high whether the crossing requires the high crossing animation
     * @throws IllegalArgumentException if the cells are not adjacent cardinal neighbors
     */
    public Climb(int x, int y, int nx, int ny, int z, boolean high) {
        this(x, y, nx, ny, z, high, false);
    }
}
