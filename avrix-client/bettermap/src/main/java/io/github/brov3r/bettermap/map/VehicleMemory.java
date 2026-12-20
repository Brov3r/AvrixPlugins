package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Last confirmed vehicle locations for one character and world. Visibility is never persisted.
 */
final class VehicleMemory {
    private static final int CAPACITY = 8192;
    private static final int CONFIRMATIONS = 3;
    private final Map<String, Sighting> known = new LinkedHashMap<>();
    private final Map<String, Integer> misses = new HashMap<>();
    private volatile boolean dirty;
    private Set<String> lastVisible = Set.of();
    private List<MapDetails.Vehicle> lastMarkers;

    record Sighting(String id, Point point, int floor, double heading, String name) {
    }

    synchronized List<MapDetails.Vehicle> observe(List<Sighting> visible, String occupied,
            Predicate<Sighting> canInspect) {
        Set<String> present = new HashSet<>();
        boolean changed = false;
        if (occupied != null && known.remove(occupied) != null) {
            misses.remove(occupied);
            changed = true;
            dirty = true;
        }
        for (Sighting car : visible) {
            present.add(car.id());
            misses.remove(car.id());
            if (!car.equals(known.get(car.id()))) {
                known.remove(car.id());
                known.put(car.id(), car);
                changed = true;
                dirty = true;
            }
        }
        while (known.size() > CAPACITY) {
            String oldest = known.keySet().iterator().next();
            known.remove(oldest);
            misses.remove(oldest);
        }
        var iterator = known.values().iterator();
        while (iterator.hasNext()) {
            Sighting car = iterator.next();
            boolean current = present.contains(car.id());
            if (!current && canInspect.test(car)) {
                // A just-loaded chunk may receive vehicles a few ticks after its squares.
                if (misses.merge(car.id(), 1, Integer::sum) >= CONFIRMATIONS) {
                    iterator.remove();
                    changed = true;
                    misses.remove(car.id());
                    dirty = true;
                    continue;
                }
            } else {
                misses.remove(car.id());
            }
        }
        if (changed || lastMarkers == null || !lastVisible.equals(present)) {
            lastVisible = present;
            List<MapDetails.Vehicle> markers = new ArrayList<>(known.size());
            for (Sighting car : known.values()) {
                markers.add(new MapDetails.Vehicle(car.point(), car.name(), car.heading(),
                        !present.contains(car.id())));
            }
            lastMarkers = List.copyOf(markers);
        }
        return lastMarkers;
    }

    boolean dirty() {
        return dirty;
    }

    synchronized String encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(known.size());
            for (Sighting car : known.values()) {
                out.writeUTF(car.id());
                out.writeDouble(car.point().x());
                out.writeDouble(car.point().y());
                out.writeInt(car.floor());
                out.writeDouble(car.heading());
                out.writeUTF(car.name());
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot serialize vehicle locations", exception);
        }
        dirty = false;
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    static VehicleMemory decode(String value) {
        VehicleMemory memory = new VehicleMemory();
        byte[] bytes = Base64.getDecoder().decode(value);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int count = in.readInt();
            if (count < 0 || count > CAPACITY) {
                throw new IllegalArgumentException("Invalid vehicle count");
            }
            for (int i = 0; i < count; i++) {
                String id = in.readUTF();
                Point point = new Point(in.readDouble(), in.readDouble());
                int floor = in.readInt();
                double heading = in.readDouble();
                if (!Double.isFinite(point.x()) || !Double.isFinite(point.y()) || !Double.isFinite(heading)) {
                    throw new IllegalArgumentException("Invalid vehicle location");
                }
                memory.known.put(id, new Sighting(id, point, floor, heading, in.readUTF()));
            }
            return memory;
        } catch (IOException exception) {
            throw new IllegalArgumentException("Cannot read vehicle locations", exception);
        }
    }
}
