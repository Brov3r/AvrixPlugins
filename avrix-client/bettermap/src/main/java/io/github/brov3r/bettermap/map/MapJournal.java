package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure journal of freehand strokes, ruler measurements and sampled movement history.
 */
final class MapJournal {
    private static final int MAX_STROKES = 128;
    private static final int MAX_STROKE_POINTS = 256;
    private static final int MAX_RULER_POINTS = 32;
    private static final int MAX_TRAIL_POINTS = 2048;
    private static final double TRAIL_MIN_STEP = 3.0;
    private static final double TELEPORT_DISTANCE = 80.0;
    private static final double HEAT_BLOCK_SIZE = 32.0;
    private static final double HEAT_BLOCK_CENTER = HEAT_BLOCK_SIZE / 2.0;

    /**
     * Active journal interaction tool.
     */
    enum Tool {
        /** Pans the map without adding journal geometry. */
        PAN,
        /** Draws freehand strokes. */
        DRAW,
        /** Places ruler measurement vertices. */
        RULER
    }

    private final List<List<Point>> strokes = new ArrayList<>();
    private final List<Point> trail = new ArrayList<>();
    private List<Point> ruler = List.of();
    private double distance;
    private boolean heat;
    private boolean tracking = true;
    private Tool tool = Tool.PAN;
    private boolean drawing;
    private boolean distanceAnchorReset = true;
    private State cachedState;
    private Map<Point, Integer> cachedHeatmap;

    /**
     * Returns a cached immutable snapshot of the journal state.
     *
     * @return current journal state, rebuilt only after an actual state change
     */
    State state() {
        if (cachedState == null) {
            cachedState = new State(strokes, trail, distance, heat, tracking);
        }
        return cachedState;
    }

    /**
     * Restores all persisted journal fields from the supplied state.
     *
     * @param state state snapshot to restore
     * @throws IllegalArgumentException if the state is null
     */
    void restore(State state) {
        if (state == null) {
            throw new IllegalArgumentException("State must not be null");
        }
        strokes.clear();
        for (List<Point> stroke : state.strokes()) {
            strokes.add(List.copyOf(stroke));
        }
        trail.clear();
        trail.addAll(state.trail());
        distance = state.distance();
        heat = state.heat();
        tracking = state.tracking();
        drawing = false;
        distanceAnchorReset = true;
        cachedState = null;
        cachedHeatmap = null;
    }

    /**
     * Returns the active interaction tool.
     *
     * @return active tool
     */
    Tool tool() {
        return tool;
    }

    /**
     * Switches the active tool and finishes any freehand stroke in progress.
     *
     * @param value requested tool, or null to keep the current tool
     */
    void tool(Tool value) {
        if (value == null || value == tool) {
            return;
        }
        end();
        tool = value;
    }

    /**
     * Starts a new freehand stroke at the supplied point.
     *
     * @param point first stroke point, ignored when null or non-finite
     */
    void begin(Point point) {
        if (!isValidPoint(point)) {
            return;
        }
        if (drawing) {
            end();
        }
        if (strokes.size() >= MAX_STROKES) {
            strokes.remove(0);
        }
        strokes.add(List.of(point));
        drawing = true;
        cachedState = null;
    }

    /**
     * Extends the active freehand stroke when the point is valid, distinct and far enough.
     *
     * @param point next stroke point, ignored when null, non-finite or too close
     * @param minDistance minimum distance from the previous stroke point in world units
     */
    void extend(Point point, double minDistance) {
        if (!drawing || !isValidPoint(point)) {
            return;
        }
        double threshold = Double.isFinite(minDistance)
                ? Math.max(0.0, minDistance) : Double.POSITIVE_INFINITY;
        List<Point> current = strokes.get(strokes.size() - 1);
        if (current.size() >= MAX_STROKE_POINTS) {
            return;
        }
        Point last = current.get(current.size() - 1);
        double step = segmentLength(last, point);
        if (!Double.isFinite(step) || step <= 0.0 || step < threshold) {
            return;
        }
        List<Point> updated = new ArrayList<>(current);
        updated.add(point);
        strokes.set(strokes.size() - 1, List.copyOf(updated));
        cachedState = null;
    }

    /**
     * Finishes the active freehand stroke, keeping its points as a completed stroke.
     */
    void end() {
        drawing = false;
    }

    /**
     * Returns an immutable deep view of all strokes, including an unfinished stroke.
     *
     * @return immutable strokes ordered from oldest to newest
     */
    List<List<Point>> strokes() {
        return state().strokes();
    }

    /**
     * Removes the last stroke or the last ruler point depending on the active tool.
     */
    void undo() {
        if (tool == Tool.RULER) {
            if (!ruler.isEmpty()) {
                ruler = List.copyOf(ruler.subList(0, ruler.size() - 1));
            }
            return;
        }
        if (strokes.isEmpty()) {
            return;
        }
        strokes.remove(strokes.size() - 1);
        drawing = false;
        cachedState = null;
    }

    /**
     * Erases all freehand strokes, including the active stroke, without changing measurements or history.
     */
    void clearStrokes() {
        end();
        if (!strokes.isEmpty()) {
            strokes.clear();
            cachedState = null;
        }
    }

    /**
     * Adds a vertex to the ruler measurement, discarding duplicates and non-finite points.
     *
     * @param point ruler vertex to add
     */
    void measure(Point point) {
        if (!isValidPoint(point) || ruler.size() >= MAX_RULER_POINTS) {
            return;
        }
        if (!ruler.isEmpty() && samePoint(ruler.get(ruler.size() - 1), point)) {
            return;
        }
        List<Point> updated = new ArrayList<>(ruler);
        updated.add(point);
        ruler = List.copyOf(updated);
    }

    /**
     * Returns the immutable ruler vertices in placement order.
     *
     * @return ruler vertices
     */
    List<Point> ruler() {
        return ruler;
    }

    /**
     * Returns the total length of the ruler polyline.
     *
     * @return measured ruler length in world units
     */
    double measured() {
        return RoadRouter.distance(ruler);
    }

    /**
     * Removes all ruler vertices.
     */
    void clearRuler() {
        ruler = List.of();
    }

    /**
     * Records a movement history sample when tracking is enabled.
     *
     * @param point sampled player position, ignored when null, non-finite or too close
     */
    void sample(Point point) {
        if (!tracking || !isValidPoint(point)) {
            return;
        }
        Point previous = trail.isEmpty() ? null : trail.get(trail.size() - 1);
        double step = 0.0;
        if (previous != null) {
            step = segmentLength(previous, point);
            if (!Double.isFinite(step) || step < TRAIL_MIN_STEP) {
                return;
            }
        }
        if (previous != null && !distanceAnchorReset && step <= TELEPORT_DISTANCE) {
            distance += step;
        }
        distanceAnchorReset = false;
        trail.add(point);
        if (trail.size() > MAX_TRAIL_POINTS) {
            trail.remove(0);
        }
        cachedState = null;
        cachedHeatmap = null;
    }

    /**
     * Reports whether movement history sampling is enabled.
     *
     * @return true when sampling is enabled
     */
    boolean tracking() {
        return tracking;
    }

    /**
     * Toggles movement history sampling and resets the distance anchor.
     */
    void toggleTracking() {
        tracking = !tracking;
        distanceAnchorReset = true;
        cachedState = null;
    }

    /**
     * Clears movement history and accumulated distance statistics.
     */
    void clearTrail() {
        boolean changed = !trail.isEmpty() || distance != 0.0;
        trail.clear();
        distance = 0.0;
        distanceAnchorReset = true;
        if (changed) {
            cachedState = null;
            cachedHeatmap = null;
        }
    }

    /**
     * Reports whether heatmap display is enabled.
     *
     * @return true when heatmap display is enabled
     */
    boolean heat() {
        return heat;
    }

    /**
     * Toggles heatmap display.
     */
    void toggleHeat() {
        heat = !heat;
        cachedState = null;
    }

    /**
     * Returns a cached immutable block-to-point-count heatmap of the current trail.
     *
     * @return unmodifiable map keyed by the center of each visited 32 by 32 block
     */
    Map<Point, Integer> heatmap() {
        if (cachedHeatmap == null) {
            Map<Point, Integer> counts = new HashMap<>();
            for (Point point : trail) {
                Point center = blockCenter(point);
                counts.merge(center, 1, Integer::sum);
            }
            cachedHeatmap = Map.copyOf(counts);
        }
        return cachedHeatmap;
    }

    /**
     * Returns an immutable snapshot of the sampled movement trail.
     *
     * @return sampled trail points ordered from oldest to newest
     */
    List<Point> trail() {
        return state().trail();
    }

    /**
     * Returns the accumulated movement distance excluding teleports.
     *
     * @return accumulated distance in world units
     */
    double distance() {
        return distance;
    }

    private static Point blockCenter(Point point) {
        double blockX = Math.floor(point.x() / HEAT_BLOCK_SIZE);
        double blockY = Math.floor(point.y() / HEAT_BLOCK_SIZE);
        return new Point(blockX * HEAT_BLOCK_SIZE + HEAT_BLOCK_CENTER,
                blockY * HEAT_BLOCK_SIZE + HEAT_BLOCK_CENTER);
    }

    private static boolean isValidPoint(Point point) {
        return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y());
    }

    private static boolean samePoint(Point first, Point second) {
        return first.x() == second.x() && first.y() == second.y();
    }

    private static double segmentLength(Point first, Point second) {
        return Math.hypot(second.x() - first.x(), second.y() - first.y());
    }

    /**
     * Immutable snapshot of journal strokes and movement history.
     *
     * @param strokes immutable strokes including any unfinished stroke
     * @param trail immutable sampled movement trail
     * @param distance accumulated movement distance excluding teleports
     * @param heat true when heatmap display is enabled
     * @param tracking true when movement history sampling is enabled
     */
    record State(List<List<Point>> strokes, List<Point> trail, double distance,
            boolean heat, boolean tracking) {
        State {
            List<List<Point>> copiedStrokes = new ArrayList<>(strokes.size());
            for (List<Point> stroke : strokes) {
                copiedStrokes.add(List.copyOf(stroke));
            }
            strokes = List.copyOf(copiedStrokes);
            trail = List.copyOf(trail);
        }
    }
}
