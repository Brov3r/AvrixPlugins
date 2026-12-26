package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Computes shortest routes over a road network represented as a bidirectional geometric graph.
 */
final class RoadRouter {
    private static final double APPROACH_LIMIT = 128.0;
    private final List<Point> nodes;
    private final List<List<Edge>> adjacency;
    private final Map<Cell, List<Segment>> buckets = new HashMap<>();
    private final List<Segment> longSegments = new ArrayList<>();
    private final double[] bestCost;
    private final int[] cameFrom;
    private final int[] seen;
    private int searchId;
    private int[] components;

    /**
     * Builds a bidirectional graph from adjacent vertices of the given roads.
     * <p>
     * Vertices are shared only when their coordinates are exactly equal. Segments with zero length and
     * duplicate undirected edges are ignored.
     *
     * @param roads roads whose polylines define the graph edges
     */
    RoadRouter(List<Road> roads) {
        List<Point> builtNodes = new ArrayList<>();
        List<List<Edge>> builtAdjacency = new ArrayList<>();
        Map<Point, Integer> nodeIndex = new HashMap<>();
        Set<Long> undirectedEdges = new HashSet<>();

        for (Road road : roads) {
            List<Point> points = road.points();
            for (int i = 1; i < points.size(); i++) {
                Point from = points.get(i - 1);
                Point to = points.get(i);
                if (from.equals(to)) {
                    continue;
                }
                double length = euclideanDistance(from, to);
                if (length == 0.0) {
                    continue;
                }
                int fromIndex = indexOf(from, builtNodes, builtAdjacency, nodeIndex);
                int toIndex = indexOf(to, builtNodes, builtAdjacency, nodeIndex);
                if (!undirectedEdges.add(edgeKey(fromIndex, toIndex))) {
                    continue;
                }
                builtAdjacency.get(fromIndex).add(new Edge(toIndex, length));
                builtAdjacency.get(toIndex).add(new Edge(fromIndex, length));
            }
        }

        this.nodes = List.copyOf(builtNodes);
        this.bestCost = new double[nodes.size()];
        this.cameFrom = new int[nodes.size()];
        this.seen = new int[nodes.size()];
        this.adjacency = builtAdjacency.stream().map(List::copyOf).toList();
    }

    /**
     * Finds the shortest route between two world positions.
     * <p>
     * Each endpoint is snapped to the nearest graph vertex, and the precise start and end points are
     * included as connectors with adjacent duplicate points removed.
     *
     * @param start precise starting world position
     * @param end precise target world position
     * @return immutable shortest point sequence, or an empty list when no route exists
     */
    List<Point> route(Point start, Point end) {
        return route(start, end, (from, to) -> true);
    }

    /**
     * Finds the shortest route between two world positions with connector validation.
     * <p>
     * Each endpoint is snapped to the nearest graph vertex. Both connector segments are tested as
     * {@code (start, startNode)} and {@code (endNode, end)} immediately after resolving the nearest
     * vertices; a rejected connector returns an empty route.
     *
     * @param start precise starting world position
     * @param end precise target world position
     * @param connectorAllowed predicate accepting or rejecting an endpoint connector segment
     * @return immutable shortest point sequence, or an empty list when no route is allowed
     */
    List<Point> route(Point start, Point end, BiPredicate<Point, Point> connectorAllowed) {
        if (nodes.isEmpty()) {
            return List.of();
        }
        int startIndex = nearestNode(start);
        int endIndex = nearestNode(end);
        if (!connectorAllowed.test(start, nodes.get(startIndex))
                || !connectorAllowed.test(nodes.get(endIndex), end)) {
            return List.of();
        }
        Snap from = new Snap(new Segment(startIndex, startIndex), nodes.get(startIndex), 0);
        Snap to = new Snap(new Segment(endIndex, endIndex), nodes.get(endIndex), 0);
        return routeBetween(start, end, from, to);
    }

    /**
     * Projects both endpoints onto the nearest accessible segments of a common road network.
     *
     * @param start starting position
     * @param end destination
     * @param connectorAllowed distance and exploration checks for both approaches
     * @return road route with the least combined approach distance, or an empty list
     */
    List<Point> connectedRoute(Point start, Point end, BiPredicate<Point, Point> connectorAllowed) {
        if (nodes.isEmpty()) {
            return List.of();
        }
        if (components == null) {
            components = labelComponents();
            indexSegments();
        }
        Map<Integer, Snap> starts = approaches(start, true, connectorAllowed);
        if (starts.isEmpty()) {
            return List.of();
        }
        Map<Integer, Snap> ends = approaches(end, false, connectorAllowed);
        double shortest = Double.POSITIVE_INFINITY;
        Snap from = null;
        Snap to = null;
        for (Map.Entry<Integer, Snap> entry : starts.entrySet()) {
            Snap target = ends.get(entry.getKey());
            if (target == null) {
                continue;
            }
            double length = entry.getValue().distance() + target.distance();
            if (length < shortest) {
                shortest = length;
                from = entry.getValue();
                to = target;
            }
        }
        return from == null ? List.of() : routeBetween(start, end, from, to);
    }

    private void indexSegments() {
        for (int i = 0; i < nodes.size(); i++) {
            Point a = nodes.get(i);
            for (Edge edge : adjacency.get(i)) {
                if (i >= edge.to()) {
                    continue;
                }
                Point b = nodes.get(edge.to());
                Segment segment = new Segment(i, edge.to());
                // Live streets are subdivided. Keep exceptional long spans out of the grid.
                if (edge.weight() > APPROACH_LIMIT * 2) {
                    longSegments.add(segment);
                } else {
                    Cell cell = new Cell(bucket((a.x() + b.x()) * 0.5), bucket((a.y() + b.y()) * 0.5));
                    buckets.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(segment);
                }
            }
        }
    }

    private static int bucket(double coordinate) {
        return (int) Math.floor(coordinate / (APPROACH_LIMIT * 2));
    }

    private Map<Integer, Snap> approaches(Point point, boolean start, BiPredicate<Point, Point> allowed) {
        Map<Integer, Snap> closest = new HashMap<>();
        int x = bucket(point.x());
        int y = bucket(point.y());
        // A segment midpoint is at most one bucket width away from a reachable endpoint.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (Segment segment : buckets.getOrDefault(new Cell(x + dx, y + dy), List.of())) {
                    approach(closest, segment, point, start, allowed);
                }
            }
        }
        for (Segment segment : longSegments) {
            approach(closest, segment, point, start, allowed);
        }
        return closest;
    }

    private void approach(Map<Integer, Snap> closest, Segment segment, Point point, boolean start,
            BiPredicate<Point, Point> allowed) {
        int component = components[segment.a()];
        Snap previous = closest.get(component);
        double limit = previous == null ? APPROACH_LIMIT : previous.distance();
        Point a = nodes.get(segment.a());
        Point b = nodes.get(segment.b());
        if (limit == 0 || point.x() < Math.min(a.x(), b.x()) - limit
                || point.x() > Math.max(a.x(), b.x()) + limit
                || point.y() < Math.min(a.y(), b.y()) - limit
                || point.y() > Math.max(a.y(), b.y()) + limit) {
            return;
        }
        Point projected = StreetGraph.closestPoint(point, a, b);
        double distance = euclideanDistance(point, projected);
        if (distance > limit || previous != null && distance >= limit) {
            return;
        }
        if (start ? allowed.test(point, projected) : allowed.test(projected, point)) {
            closest.put(component, new Snap(segment, projected, distance));
            return;
        }
        // The perpendicular approach may be hidden even though one end is accessible.
        if (projected != a) {
            considerVertex(closest, component, segment.a(), point, start, allowed);
        }
        if (projected != b) {
            considerVertex(closest, component, segment.b(), point, start, allowed);
        }
    }

    private void considerVertex(Map<Integer, Snap> closest, int component, int index, Point point,
            boolean start, BiPredicate<Point, Point> allowed) {
        Point node = nodes.get(index);
        double distance = euclideanDistance(node, point);
        Snap previous = closest.get(component);
        if (distance <= APPROACH_LIMIT && (previous == null || distance < previous.distance())
                && (start ? allowed.test(point, node) : allowed.test(node, point))) {
            closest.put(component, new Snap(new Segment(index, index), node, distance));
        }
    }

    private int[] labelComponents() {
        int[] labels = new int[nodes.size()];
        Arrays.fill(labels, -1);
        int[] queue = new int[nodes.size()];
        for (int root = 0; root < labels.length; root++) {
            if (labels[root] >= 0) {
                continue;
            }
            labels[root] = root;
            queue[0] = root;
            int count = 1;
            for (int i = 0; i < count; i++) {
                for (Edge edge : adjacency.get(queue[i])) {
                    if (labels[edge.to()] == -1) {
                        labels[edge.to()] = root;
                        queue[count++] = edge.to();
                    }
                }
            }
        }
        return labels;
    }

    private List<Point> routeBetween(Point start, Point end, Snap from, Snap to) {
        boolean direct = from.segment().equals(to.segment());
        List<Integer> nodePath = direct ? List.of() : findPath(from, to);
        if (!direct && nodePath.isEmpty()) {
            return List.of();
        }
        List<Point> path = new ArrayList<>(nodePath.size() + 4);
        appendIfDistinct(path, start);
        appendIfDistinct(path, from.point());
        for (int node : nodePath) {
            appendIfDistinct(path, nodes.get(node));
        }
        appendIfDistinct(path, to.point());
        appendIfDistinct(path, end);
        return List.copyOf(path);
    }

    /**
     * Returns the nearest road graph node to a world position.
     *
     * @param point world position to match
     * @return nearest graph node, or null when the graph has no nodes
     */
    Point nearest(Point point) {
        if (nodes.isEmpty()) {
            return null;
        }
        return nodes.get(nearestNode(point));
    }

    /**
     * Computes the total geometric length of a point sequence.
     *
     * @param path ordered points whose consecutive segments are measured
     * @return sum of Euclidean distances between consecutive points, or zero for fewer than two points
     */
    static double distance(List<Point> path) {
        double total = 0.0;
        for (int i = 1; i < path.size(); i++) {
            total += euclideanDistance(path.get(i - 1), path.get(i));
        }
        return total;
    }

    private static int indexOf(Point point, List<Point> builtNodes, List<List<Edge>> builtAdjacency,
            Map<Point, Integer> nodeIndex) {
        Integer existing = nodeIndex.get(point);
        if (existing != null) {
            return existing;
        }
        int index = builtNodes.size();
        builtNodes.add(point);
        builtAdjacency.add(new ArrayList<>());
        nodeIndex.put(point, index);
        return index;
    }

    private static long edgeKey(int first, int second) {
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        return ((long) low << 32) | (high & 0xFFFFFFFFL);
    }

    private static double euclideanDistance(Point first, Point second) {
        return Math.hypot(first.x() - second.x(), first.y() - second.y());
    }

    private int nearestNode(Point point) {
        int nearest = 0;
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        for (int i = 0; i < nodes.size(); i++) {
            Point node = nodes.get(i);
            double dx = node.x() - point.x();
            double dy = node.y() - point.y();
            double distanceSquared = dx * dx + dy * dy;
            if (distanceSquared < bestDistanceSquared) {
                bestDistanceSquared = distanceSquared;
                nearest = i;
            }
        }
        return nearest;
    }

    private List<Integer> findPath(Snap from, Snap to) {
        if (++searchId == 0) {
            Arrays.fill(seen, 0);
            searchId = 1;
        }
        PriorityQueue<QueueEntry> open = new PriorityQueue<>(
                Comparator.comparingDouble(QueueEntry::estimate).thenComparingInt(QueueEntry::node));
        // Treat each projection as a temporary vertex connected to both ends of its street segment.
        seed(open, from, from.segment().a(), to.point());
        if (from.segment().a() != from.segment().b()) {
            seed(open, from, from.segment().b(), to.point());
        }
        while (!open.isEmpty()) {
            QueueEntry current = open.poll();
            if (current.cost() > bestCost[current.node()]) {
                continue;
            }
            // At either endpoint the straight-line estimate is the exact final distance on the road.
            if (current.node() == to.segment().a() || current.node() == to.segment().b()) {
                return reconstructPath(current.node());
            }
            for (Edge edge : adjacency.get(current.node())) {
                double nextCost = current.cost() + edge.weight();
                if (seen[edge.to()] != searchId || nextCost < bestCost[edge.to()]) {
                    seen[edge.to()] = searchId;
                    bestCost[edge.to()] = nextCost;
                    cameFrom[edge.to()] = current.node();
                    double estimate = nextCost + euclideanDistance(nodes.get(edge.to()), to.point());
                    open.add(new QueueEntry(edge.to(), estimate, nextCost));
                }
            }
        }
        return List.of();
    }

    private void seed(PriorityQueue<QueueEntry> open, Snap from, int index, Point target) {
        double cost = euclideanDistance(from.point(), nodes.get(index));
        seen[index] = searchId;
        bestCost[index] = cost;
        cameFrom[index] = -1;
        open.add(new QueueEntry(index, cost + euclideanDistance(nodes.get(index), target), cost));
    }

    private List<Integer> reconstructPath(int current) {
        List<Integer> path = new ArrayList<>();
        while (current >= 0) {
            path.add(current);
            current = cameFrom[current];
        }
        Collections.reverse(path);
        return path;
    }

    private static void appendIfDistinct(List<Point> path, Point point) {
        if (path.isEmpty() || !path.get(path.size() - 1).equals(point)) {
            path.add(point);
        }
    }

    private record Cell(int x, int y) {
    }

    private record Segment(int a, int b) {
    }

    private record Snap(Segment segment, Point point, double distance) {
    }

    private record Edge(int to, double weight) {
    }

    private record QueueEntry(int node, double estimate, double cost) {
    }
}
