package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Point;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Weighted terrain search for areas without a connected street route.
 */
final class LocalRoute {
    private static final int MARGIN = 32;
    private static final int MAX_CELLS = 512;
    private static final int MAX_STEP = 8;
    private static final int TARGET_AREA = 128 * 128;
    private static final byte ROAD = 1;
    private static final byte GROUND = 2;
    private static final byte FOREST = 3;
    private static final byte BLOCKED = 0;

    private final int left;
    private final int top;
    private final int width;
    private final int height;
    private final int stride;
    private final byte[] cells;
    private final WorldFog fog;
    private int minimumWeight = FOREST;

    private LocalRoute(Point start, Point end, WorldFog fog, int stride) {
        this.fog = fog;
        this.stride = stride;
        left = (int) Math.floor(Math.min(start.x(), end.x()) / stride) * stride - MARGIN;
        top = (int) Math.floor(Math.min(start.y(), end.y()) / stride) * stride - MARGIN;
        width = (int) ((Math.max(start.x(), end.x()) - left + MARGIN) / stride) + 1;
        height = (int) ((Math.max(start.y(), end.y()) - top + MARGIN) / stride) + 1;
        cells = new byte[width * height];
    }

    static List<Point> find(MapScene scene, WorldFog fog, Point start, Point end) {
        return find(scene, fog, start, end, false);
    }

    static List<Point> find(MapScene scene, WorldFog fog, Point start, Point end, boolean throughFog) {
        double dx = Math.abs(end.x() - start.x());
        double dy = Math.abs(end.y() - start.y());
        double span = Math.max(dx, dy);
        if (!fog.contains(start) || !fog.contains(end) || span > MAX_CELLS * MAX_STEP
                || !throughFog && (!fog.known(start) || !fog.known(end))) {
            return List.of();
        }
        // Powers of two keep every search cell inside a single exploration block.
        int stride = 1;
        while (span > MAX_CELLS * stride) {
            stride *= 2;
        }
        int finest = stride;
        double area = (dx + 2 * MARGIN) * (dy + 2 * MARGIN);
        while (stride < MAX_STEP && area > TARGET_AREA * stride * stride) {
            stride *= 2;
        }
        // A coarse cell can cover both a narrow passage and a wall. Retry at finer resolution.
        for (; stride >= finest; stride /= 2) {
            LocalRoute search = new LocalRoute(start, end, fog, stride);
            if (!search.load(scene.areas(), start, end, throughFog)) {
                return List.of();
            }
            List<Point> path = search.route(start, end);
            if (!path.isEmpty()) {
                return path;
            }
        }
        return List.of();
    }

    private boolean load(List<Area> areas, Point start, Point end, boolean throughFog) {
        BufferedImage mask = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = mask.createGraphics();
        try {
            graphics.scale(1.0 / stride, 1.0 / stride);
            graphics.translate(-left, -top);
            graphics.setStroke(new BasicStroke(stride));
            boolean terrain = false;
            graphics.setColor(Color.GRAY);
            for (Area area : areas) {
                if (area.kind() == Kind.FOREST || area.kind() == Kind.PARK) {
                    Path2D path = polygon(area);
                    if (path != null) {
                        terrain = true;
                        if (area.kind() == Kind.FOREST) {
                            graphics.fill(path);
                        }
                    }
                }
            }
            graphics.setColor(Color.WHITE);
            for (Area area : areas) {
                if (area.kind() == Kind.ROAD || area.kind() == Kind.HIGHWAY) {
                    Path2D path = polygon(area);
                    if (path != null) {
                        graphics.fill(path);
                        if (stride > 1) {
                            graphics.draw(path);
                        }
                        terrain = true;
                    }
                }
            }
            if (!terrain && !throughFog) {
                return false;
            }
            byte[] pixels = ((DataBufferByte) mask.getRaster().getDataBuffer()).getData();
            for (int i = 0; i < pixels.length; i++) {
                cells[i] = pixels[i] == 0 ? GROUND : (pixels[i] & 255) == 255 ? ROAD : FOREST;
            }
            Arrays.fill(pixels, (byte) 0);
            for (Area area : areas) {
                switch (area.kind()) {
                    case HOUSE, SHOP, CIVIC, INDUSTRY, WATER -> {
                        Path2D path = polygon(area);
                        if (path != null && (area.kind() == Kind.WATER
                                || !path.contains(start.x(), start.y()) && !path.contains(end.x(), end.y()))) {
                            graphics.fill(path);
                            if (stride > 1) {
                                graphics.draw(path);
                            }
                        }
                    }
                    default -> { }
                }
            }
            for (int y = 0; y < height; y++) {
                double worldY = top + (y + 0.5) * stride;
                for (int x = 0; x < width; x++) {
                    int i = y * width + x;
                    double worldX = left + (x + 0.5) * stride;
                    boolean available = throughFog ? fog.contains(worldX, worldY) : fog.known(worldX, worldY);
                    if (pixels[i] != 0 || !available) {
                        cells[i] = BLOCKED;
                    } else {
                        minimumWeight = Math.min(minimumWeight, cells[i]);
                    }
                }
            }
            return true;
        } finally {
            graphics.dispose();
        }
    }

    private Path2D polygon(Area area) {
        List<Point> points = area.points();
        if (points.size() < 3) {
            return null;
        }
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Point point : points) {
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
        }
        if (minX >= left + width * stride || minY >= top + height * stride || maxX <= left || maxY <= top) {
            return null;
        }
        Path2D path = new Path2D.Double();
        path.moveTo(points.getFirst().x(), points.getFirst().y());
        for (int i = 1; i < points.size(); i++) {
            path.lineTo(points.get(i).x(), points.get(i).y());
        }
        path.closePath();
        return path;
    }

    private List<Point> route(Point start, Point end) {
        int source = index(start);
        int target = index(end);
        if (cells[source] == BLOCKED || cells[target] == BLOCKED) {
            return List.of();
        }
        int[] cost = new int[cells.length];
        int[] previous = new int[cells.length];
        Arrays.fill(cost, Integer.MAX_VALUE);
        cost[source] = 0;
        PriorityQueue<Step> open = new PriorityQueue<>(Comparator.comparingInt(Step::estimate)
                .thenComparingInt(step -> -step.cost())
                .thenComparingInt(Step::index));
        open.add(new Step(source, 0, 0));
        while (!open.isEmpty()) {
            Step step = open.poll();
            int here = step.index();
            if (cost[here] != step.cost()) {
                continue;
            }
            if (here == target) {
                return trace(start, end, previous);
            }
            int x = here % width;
            int y = here / width;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (x + dx < 0 || x + dx >= width || y + dy < 0 || y + dy >= height) {
                        continue;
                    }
                    int next = here + dx + dy * width;
                    if (next == here || cells[next] == BLOCKED
                            || cells[here + dx] == BLOCKED || cells[here + dy * width] == BLOCKED) {
                        continue;
                    }
                    boolean diagonal = dx != 0 && dy != 0;
                    // A diagonal between two road tiles can still cut across the grass at a junction.
                    int weight = cells[next];
                    if (diagonal) {
                        weight = Math.max(weight, Math.max(cells[here + dx], cells[here + dy * width]));
                    }
                    int length = diagonal ? 14 : 10;
                    int candidate = cost[here] + length * weight;
                    if (candidate < cost[next]) {
                        cost[next] = candidate;
                        previous[next] = here;
                        int rx = Math.abs(target % width - x - dx);
                        int ry = Math.abs(target / width - y - dy);
                        int estimate = candidate + minimumWeight * (10 * Math.max(rx, ry) + 4 * Math.min(rx, ry));
                        open.add(new Step(next, candidate, estimate));
                    }
                }
            }
        }
        return List.of();
    }

    private List<Point> trace(Point start, Point end, int[] previous) {
        int source = index(start);
        int current = index(end);
        List<Point> result = new ArrayList<>();
        result.add(end);
        int direction = 0;
        while (current != source) {
            int parent = previous[current];
            if (current - parent != direction && direction != 0) {
                result.add(center(current));
            }
            direction = current - parent;
            current = parent;
        }
        result.add(start);
        Collections.reverse(result);
        return List.copyOf(result);
    }

    private Point center(int index) {
        return new Point(left + (index % width + 0.5) * stride, top + (index / width + 0.5) * stride);
    }

    private int index(Point point) {
        return (int) ((point.y() - top) / stride) * width + (int) ((point.x() - left) / stride);
    }

    private record Step(int index, int cost, int estimate) {
    }
}
