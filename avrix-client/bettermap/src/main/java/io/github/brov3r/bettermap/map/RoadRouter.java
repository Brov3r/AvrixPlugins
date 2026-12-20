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
    private final List<Point> nodes;
    private final List<List<Edge>> adjacency;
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
        return routeBetween(start, end, startIndex, endIndex);
    }

    /**
     * Tries the closest reachable pair on one network if the nearest streets are disconnected.
     *
     * @param start starting position
     * @param end destination
     * @param connectorAllowed distance and exploration checks for both approaches
     * @return road route with the least combined approach distance, or an empty list
     */
    List<Point> connectedRoute(Point start, Point end, BiPredicate<Point, Point> connectorAllowed) {
        List<Point> nearest = route(start, end, connectorAllowed);
        if (!nearest.isEmpty() || nodes.isEmpty()) {
            return nearest;
        }
        if (components == null) {
            components = labelComponents();
        }
        Map<Integer, Integer> starts = new HashMap<>();
        Map<Integer, Integer> ends = new HashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            int component = components[i];
            Point node = nodes.get(i);
            if (connectorAllowed.test(start, node)) {
                keepClosest(starts, component, i, start);
            }
            if (connectorAllowed.test(node, end)) {
                keepClosest(ends, component, i, end);
            }
        }
        double shortest = Double.POSITIVE_INFINITY;
        int from = -1;
        int to = -1;
        for (Map.Entry<Integer, Integer> entry : starts.entrySet()) {
            Integer target = ends.get(entry.getKey());
            if (target == null) {
                continue;
            }
            double length = euclideanDistance(start, nodes.get(entry.getValue()))
                    + euclideanDistance(nodes.get(target), end);
            if (length < shortest) {
                shortest = length;
                from = entry.getValue();
                to = target;
            }
        }
        return from < 0 ? List.of() : routeBetween(start, end, from, to);
    }

    private void keepClosest(Map<Integer, Integer> candidates, int component, int index, Point point) {
        Integer previous = candidates.get(component);
        if (previous == null || euclideanDistance(point, nodes.get(index))
                < euclideanDistance(point, nodes.get(previous))) {
            candidates.put(component, index);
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

    private List<Point> routeBetween(Point start, Point end, int startIndex, int endIndex) {
        List<Integer> nodePath = findPath(startIndex, endIndex);
        if (nodePath.isEmpty()) {
            return List.of();
        }
        List<Point> path = new ArrayList<>(nodePath.size() + 2);
        appendIfDistinct(path, start);
        for (int node : nodePath) {
            appendIfDistinct(path, nodes.get(node));
        }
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

    private List<Integer> findPath(int startIndex, int endIndex) {
        if (startIndex == endIndex) {
            return List.of(startIndex);
        }
        int nodeCount = nodes.size();
        double[] bestCost = new double[nodeCount];
        Arrays.fill(bestCost, Double.POSITIVE_INFINITY);
        int[] cameFrom = new int[nodeCount];
        Arrays.fill(cameFrom, -1);
        PriorityQueue<QueueEntry> open = new PriorityQueue<>(
                Comparator.comparingDouble(QueueEntry::estimate).thenComparingInt(QueueEntry::node));
        bestCost[startIndex] = 0.0;
        open.add(new QueueEntry(startIndex, heuristic(startIndex, endIndex), 0.0));

        while (!open.isEmpty()) {
            QueueEntry current = open.poll();
            if (current.cost() > bestCost[current.node()]) {
                continue;
            }
            if (current.node() == endIndex) {
                return reconstructPath(cameFrom, startIndex, endIndex);
            }
            for (Edge edge : adjacency.get(current.node())) {
                double nextCost = current.cost() + edge.weight();
                if (nextCost < bestCost[edge.to()]) {
                    bestCost[edge.to()] = nextCost;
                    cameFrom[edge.to()] = current.node();
                    open.add(new QueueEntry(edge.to(),
                            nextCost + heuristic(edge.to(), endIndex), nextCost));
                }
            }
        }
        return List.of();
    }

    private double heuristic(int fromIndex, int toIndex) {
        return euclideanDistance(nodes.get(fromIndex), nodes.get(toIndex));
    }

    private static List<Integer> reconstructPath(int[] cameFrom, int startIndex, int endIndex) {
        List<Integer> path = new ArrayList<>();
        int current = endIndex;
        while (current != startIndex) {
            path.add(current);
            current = cameFrom[current];
        }
        path.add(startIndex);
        Collections.reverse(path);
        return path;
    }

    private static void appendIfDistinct(List<Point> path, Point point) {
        if (path.isEmpty() || !path.get(path.size() - 1).equals(point)) {
            path.add(point);
        }
    }

    private record Edge(int to, double weight) {
    }

    private record QueueEntry(int node, double estimate, double cost) {
    }
}
