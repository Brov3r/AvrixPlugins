package io.github.brov3r.citizens.movement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Incremental bounded 8-way A* route search over walking and climbing grid edges.
 */
final class Route {

    static final int MAX_EXPANSIONS = 1536;
    static final int EXPANSIONS_PER_ADVANCE = 48;
    static final int RADIUS = 64;

    private static final int CARDINAL_COST = 10;
    private static final int DIAGONAL_COST = 14;
    private static final int LOW_CLIMB_COST = 23;
    private static final int HIGH_CLIMB_COST = 45;
    private static final int DOOR_COST = 16;
    private static final int WINDOW_COST = 35;

    private static final int[][] DIRECTIONS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final Comparator<Node> NODE_ORDER = Comparator
            .comparingInt(Node::f)
            .thenComparingInt(Node::h)
            .thenComparingInt(Node::bends)
            .thenComparingInt(Node::x)
            .thenComparingInt(Node::y);

    private final int startX;
    private final int startY;
    private final int z;
    private final int targetX;
    private final int targetY;
    private final WorldGrid.StepCheck check;
    private final DirectedEdge excludedPassage;
    private final long startKey;
    private final PriorityQueue<Node> open = new PriorityQueue<>(NODE_ORDER);
    private final Map<Long, Integer> bestCost = new HashMap<>();
    private final Map<Long, Long> parents = new HashMap<>();
    private final Map<Long, Edge> parentEdges = new HashMap<>();

    private Status status = Status.PLANNING;
    private boolean expansionLimit;
    private int expansions;
    private List<Cell> path = List.of();
    private List<Edge> edges = List.of();

    /**
     * Creates a search from the start cell toward a cardinal neighbor of the target tile.
     *
     * @param startX start cell x coordinate
     * @param startY start cell y coordinate
     * @param z vertical level of all cells in the search
     * @param targetX target tile x coordinate excluded from the path
     * @param targetY target tile y coordinate excluded from the path
     * @param check step traversability predicate
     */
    Route(int startX, int startY, int z, int targetX, int targetY, WorldGrid.StepCheck check) {
        this(startX, startY, z, targetX, targetY, check, null);
    }

    /**
     * Creates a search that additionally refuses passage traversal on one directed edge.
     *
     * @param startX start cell x coordinate
     * @param startY start cell y coordinate
     * @param z vertical level of all cells in the search
     * @param targetX target tile x coordinate excluded from the path
     * @param targetY target tile y coordinate excluded from the path
     * @param check step traversability predicate
     * @param excludedPassage directed passage edge to avoid, may be null
     */
    Route(int startX, int startY, int z, int targetX, int targetY, WorldGrid.StepCheck check,
            DirectedEdge excludedPassage) {
        this.startX = startX;
        this.startY = startY;
        this.z = z;
        this.targetX = targetX;
        this.targetY = targetY;
        this.check = check;
        this.excludedPassage = excludedPassage;
        this.startKey = key(startX, startY);
        int startHeuristic = heuristic(startX, startY);
        bestCost.put(startKey, 0);
        open.add(new Node(startX, startY, 0, startHeuristic, startHeuristic, 0, -1));
    }

    /**
     * Advances the search by at most the per-tick expansion budget.
     *
     * @return current search status after the expansions
     */
    Status step() {
        for (int i = 0; i < EXPANSIONS_PER_ADVANCE && status == Status.PLANNING; i++) {
            expandOne();
        }
        return status;
    }

    /**
     * Returns the current search status.
     *
     * @return search status
     */
    Status status() {
        return status;
    }

    /**
     * Returns the failure cause after the search ends without a path.
     *
     * @return failure cause containing search exhaustion or expansion limit, or an empty string
     *         before the search fails
     */
    String noPathReason() {
        if (status != Status.NO_PATH) {
            return "";
        }
        return expansionLimit ? "expansion limit" : "search exhausted";
    }

    /**
     * Returns the reconstructed cell path from start to goal when the search succeeded.
     *
     * @return immutable path ordered from start cell to goal cell, or an empty list before success
     */
    List<Cell> path() {
        return path;
    }

    /**
     * Returns the edge kinds corresponding to each consecutive pair of cells in the path.
     *
     * @return immutable edge list matching the path transitions
     */
    List<Edge> edges() {
        return edges;
    }

    private void expandOne() {
        if (expansions >= MAX_EXPANSIONS) {
            expansionLimit = true;
            status = Status.NO_PATH;
            return;
        }
        Node node = poll();
        if (node == null) {
            status = Status.NO_PATH;
            return;
        }
        expansions++;
        long nodeKey = key(node.x(), node.y());
        if (isGoal(node.x(), node.y())) {
            reconstruct(nodeKey);
            status = Status.FOUND;
            return;
        }
        if (expansions >= MAX_EXPANSIONS) {
            expansionLimit = true;
            status = Status.NO_PATH;
            return;
        }
        for (int directionIndex = 0; directionIndex < DIRECTIONS.length; directionIndex++) {
            int dx = DIRECTIONS[directionIndex][0];
            int dy = DIRECTIONS[directionIndex][1];
            int nx = node.x() + dx;
            int ny = node.y() + dy;
            if (Math.abs(nx - startX) + Math.abs(ny - startY) > RADIUS) {
                continue;
            }
            if (nx == targetX && ny == targetY) {
                continue;
            }
            long neighborKey = key(nx, ny);
            Integer known = bestCost.get(neighborKey);
            boolean diagonal = dx != 0 && dy != 0;
            int minimumCost = diagonal ? DIAGONAL_COST : CARDINAL_COST;
            if (known != null && known <= node.g() + minimumCost) {
                continue;
            }
            Edge edge;
            int edgeCost;
            int penalty = check.penalty(nx, ny, z);
            if (diagonal) {
                if (!canWalkDiagonal(node.x(), node.y(), nx, ny)) {
                    continue;
                }
                edge = new Edge(dx, dy, null, false);
                edgeCost = DIAGONAL_COST + penalty;
            } else if (check.canWalk(node.x(), node.y(), nx, ny, z)) {
                edge = new Edge(dx, dy, null, false);
                edgeCost = CARDINAL_COST + penalty;
            } else {
                Passage passage = check.passage(node.x(), node.y(), nx, ny, z);
                if (passage != null && isExcludedPassage(node.x(), node.y(), nx, ny)) {
                    passage = null;
                }
                if (passage != null) {
                    if (passage.window()) {
                        Climb climb = new Climb(node.x(), node.y(), nx, ny, z, false, true);
                        edge = new Edge(dx, dy, climb, false, passage);
                        edgeCost = WINDOW_COST + penalty;
                    } else {
                        edge = new Edge(dx, dy, null, false, passage);
                        edgeCost = DOOR_COST + penalty;
                    }
                } else {
                    Climb climb = check.climb(node.x(), node.y(), nx, ny, z);
                    if (climb == null) {
                        continue;
                    }
                    edge = new Edge(dx, dy, climb, false);
                    edgeCost = (climb.high() ? HIGH_CLIMB_COST : LOW_CLIMB_COST) + penalty;
                }
            }
            int cost = node.g() + edgeCost;
            if (known != null && known <= cost) {
                continue;
            }
            bestCost.put(neighborKey, cost);
            parents.put(neighborKey, nodeKey);
            parentEdges.put(neighborKey, edge);
            int heuristic = heuristic(nx, ny);
            int bends = node.bends() + (node.dir() >= 0 && node.dir() != directionIndex ? 1 : 0);
            open.add(new Node(nx, ny, cost, cost + heuristic, heuristic, bends, directionIndex));
        }
        if (open.isEmpty()) {
            status = Status.NO_PATH;
        }
    }

    private boolean canWalkDiagonal(int x, int y, int nx, int ny) {
        if (nx == targetX && y == targetY) {
            return false;
        }
        if (x == targetX && ny == targetY) {
            return false;
        }
        return check.canWalk(x, y, nx, ny, z);
    }

    private Node poll() {
        while (!open.isEmpty()) {
            Node node = open.poll();
            Integer known = bestCost.get(key(node.x(), node.y()));
            if (known != null && known == node.g()) {
                return node;
            }
        }
        return null;
    }

    private boolean isGoal(int x, int y) {
        if (Math.abs(x - targetX) + Math.abs(y - targetY) != 1) {
            return false;
        }
        if (check.canApproach(x, y, targetX, targetY, z)) {
            return true;
        }
        if (isExcludedPassage(x, y, targetX, targetY)) {
            return false;
        }
        Passage passage = check.passage(x, y, targetX, targetY, z);
        return passage != null && !passage.window();
    }

    private boolean isExcludedPassage(int x, int y, int nx, int ny) {
        return excludedPassage != null
                && excludedPassage.x() == x
                && excludedPassage.y() == y
                && excludedPassage.nx() == nx
                && excludedPassage.ny() == ny;
    }

    private int heuristic(int x, int y) {
        int toRight = octile(x, y, targetX + 1, targetY);
        int toLeft = octile(x, y, targetX - 1, targetY);
        int toDown = octile(x, y, targetX, targetY + 1);
        int toUp = octile(x, y, targetX, targetY - 1);
        return Math.min(Math.min(toRight, toLeft), Math.min(toDown, toUp));
    }

    private static int octile(int x, int y, int gx, int gy) {
        int dx = Math.abs(x - gx);
        int dy = Math.abs(y - gy);
        int diagonal = Math.min(dx, dy);
        int straight = Math.max(dx, dy) - diagonal;
        return DIAGONAL_COST * diagonal + CARDINAL_COST * straight;
    }

    private void reconstruct(long goalKey) {
        List<Cell> cells = new ArrayList<>();
        List<Edge> edgeList = new ArrayList<>();
        long current = goalKey;
        while (true) {
            cells.add(new Cell(xOf(current), yOf(current)));
            if (current == startKey) {
                break;
            }
            Long parent = parents.get(current);
            Edge edge = parentEdges.get(current);
            if (parent == null || edge == null) {
                break;
            }
            edgeList.add(edge);
            current = parent;
        }
        Collections.reverse(cells);
        Collections.reverse(edgeList);
        path = List.copyOf(cells);
        edges = List.copyOf(edgeList);
    }

    private static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static int xOf(long key) {
        return (int) (key >> 32);
    }

    private static int yOf(long key) {
        return (int) key;
    }

    /**
     * Result state of the incremental search.
     */
    enum Status {
        /** More expansions are required before a result is known. */
        PLANNING,
        /** A path to a goal neighbor has been found. */
        FOUND,
        /** No path exists within the search bounds. */
        NO_PATH
    }

    /**
     * Grid cell coordinate.
     *
     * @param x cell x coordinate
     * @param y cell y coordinate
     */
    record Cell(int x, int y) {
    }

    /**
     * Transition from one path cell to the next.
     *
     * @param dx x offset of the transition
     * @param dy y offset of the transition
     * @param climb fence or window crossing that traverses the edge, or null for walking
     * @param smoothed whether the walking transition is a string-pulled direct segment
     * @param passage door or window passage that must be opened for the edge, or null when none
     */
    record Edge(int dx, int dy, Climb climb, boolean smoothed, Passage passage) {
        /**
         * Creates an edge without an interactive passage.
         *
         * @param dx x offset of the transition
         * @param dy y offset of the transition
         * @param climb crossing that traverses the edge, or null for walking
         * @param smoothed whether the walking transition is a string-pulled direct segment
         */
        Edge(int dx, int dy, Climb climb, boolean smoothed) {
            this(dx, dy, climb, smoothed, null);
        }

        /**
         * Returns whether the transition spans both grid axes.
         *
         * @return true when both offsets are non-zero
         */
        boolean diagonal() {
            return dx != 0 && dy != 0;
        }
    }

    private record Node(int x, int y, int g, int f, int h, int bends, int dir) {
    }

    /**
     * Directed passage edge between two adjacent cells.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     */
    record DirectedEdge(int x, int y, int nx, int ny) {
    }
}
