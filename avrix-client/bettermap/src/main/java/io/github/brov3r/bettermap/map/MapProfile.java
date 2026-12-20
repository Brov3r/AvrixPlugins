package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapSession.Category;
import io.github.brov3r.bettermap.map.MapSession.Layer;
import io.github.brov3r.bettermap.map.MapSession.Pin;
import io.github.brov3r.bettermap.map.MapSession.Theme;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Immutable persisted snapshot of BetterMap preferences, markers and journal data.
 *
 * @param theme selected map visual theme
 * @param layers visible map layers
 * @param pins user and automatic map pins
 * @param layout minimap layout preferences
 * @param journal map journal strokes, trail and tracking state
 * @param view full map camera and filter preferences
 */
record MapProfile(Theme theme, Set<Layer> layers, List<Pin> pins,
                  MiniLayout.State layout, MapJournal.State journal, View view) {
    private static final int VERSION = 2;
    private static final int MAX_ENCODED_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PINS = 4096;
    private static final int MAX_NAME_LENGTH = 1024;
    private static final int MAX_STROKES = 128;
    private static final int MAX_STROKE_POINTS = 256;
    private static final int MAX_TRAIL_POINTS = 2048;

    record View(double scale, double angle, Integer floor, Category filter) {
        static final View DEFAULT = new View(MapSession.MAIN_SCALE, 0, null, null);

        View {
            if (!Double.isFinite(scale) || scale <= 0 || !Double.isFinite(angle)
                    || floor != null && (floor < -32 || floor > 31)) {
                throw new IllegalArgumentException("Invalid map view");
            }
        }
    }

    MapProfile(Theme theme, Set<Layer> layers, List<Pin> pins, MiniLayout.State layout, MapJournal.State journal) {
        this(theme, layers, pins, layout, journal, View.DEFAULT);
    }

    MapProfile {
        if (view == null) {
            throw new IllegalArgumentException("View must not be null");
        }
        if (theme == null) {
            throw new IllegalArgumentException("Theme must not be null");
        }
        if (layers == null) {
            throw new IllegalArgumentException("Layers must not be null");
        }
        EnumSet<Layer> copiedLayers = EnumSet.noneOf(Layer.class);
        for (Layer layer : layers) {
            if (layer == null) {
                throw new IllegalArgumentException("Layer must not be null");
            }
            copiedLayers.add(layer);
        }
        layers = Collections.unmodifiableSet(copiedLayers);
        pins = copyPins(pins);
        if (layout == null) {
            throw new IllegalArgumentException("Layout must not be null");
        }
        validateLayout(layout);
        if (journal == null) {
            throw new IllegalArgumentException("Journal must not be null");
        }
        journal = copyJournal(journal);
    }

    /**
     * Returns the classic profile with optional tracking overlays hidden and an empty journal.
     *
     * @return default immutable profile
     */
    static MapProfile defaults() {
        return new MapProfile(Theme.CLASSIC, Layer.defaults(), List.of(),
                new MiniLayout(false).state(), new MapJournal().state());
    }

    /**
     * Returns a profile with the automatic marker for death or parking replaced and other pins preserved.
     *
     * @param category marker category to replace automatically
     * @param point map position of the new automatic marker
     * @return new profile with the replaced automatic marker, or this profile for non-automatic categories
     */
    MapProfile automatic(Category category, Point point) {
        String name;
        if (category == Category.DEATH) {
            name = "Last death";
        } else if (category == Category.PARKING) {
            name = "Parked car";
        } else {
            return this;
        }
        if (point == null) {
            throw new IllegalArgumentException("Automatic pin point must not be null");
        }
        List<Pin> updated = new ArrayList<>(pins.size() + 1);
        for (Pin pin : pins) {
            if (pin.category() != category) {
                updated.add(pin);
            }
        }
        updated.add(new Pin(name, point, category));
        return new MapProfile(theme, layers, updated, layout, journal, view);
    }

    /**
     * Merges a widget change against this live profile while preserving automatic markers changed since
     * the expected snapshot.
     *
     * @param expected profile snapshot the widget based its change on
     * @param latest profile proposed by the widget
     * @return latest profile when no automatic marker changed, otherwise latest fields with merged pins
     */
    MapProfile mergeAutomatic(MapProfile expected, MapProfile latest) {
        if (latest == null) {
            return this;
        }
        if (expected == null || expected == this || expected.pins().equals(pins)) {
            return latest;
        }
        boolean deathChanged = !sameCategoryPins(expected.pins(), pins, Category.DEATH);
        boolean parkingChanged = !sameCategoryPins(expected.pins(), pins, Category.PARKING);
        if (!deathChanged && !parkingChanged) {
            return latest;
        }
        List<Pin> merged = new ArrayList<>(latest.pins().size() + pins.size());
        for (Pin pin : latest.pins()) {
            Category category = pin.category();
            if ((category == Category.DEATH && deathChanged)
                    || (category == Category.PARKING && parkingChanged)) {
                continue;
            }
            merged.add(pin);
        }
        for (Pin pin : pins) {
            Category category = pin.category();
            if ((category == Category.DEATH && deathChanged)
                    || (category == Category.PARKING && parkingChanged)) {
                merged.add(pin);
            }
        }
        return new MapProfile(latest.theme(), latest.layers(), merged, latest.layout(),
                latest.journal(), latest.view());
    }

    private static boolean sameCategoryPins(List<Pin> first, List<Pin> second, Category category) {
        int firstIndex = 0;
        int secondIndex = 0;
        while (true) {
            while (firstIndex < first.size() && first.get(firstIndex).category() != category) {
                firstIndex++;
            }
            while (secondIndex < second.size() && second.get(secondIndex).category() != category) {
                secondIndex++;
            }
            if (firstIndex >= first.size() || secondIndex >= second.size()) {
                return firstIndex >= first.size() && secondIndex >= second.size();
            }
            if (!first.get(firstIndex).equals(second.get(secondIndex))) {
                return false;
            }
            firstIndex++;
            secondIndex++;
        }
    }

    /**
     * Encodes this profile into a versioned Base64 string.
     *
     * @return Base64 encoded profile
     * @throws IllegalArgumentException when the encoded form exceeds 4 MiB
     * @throws IllegalStateException when binary encoding fails unexpectedly
     */
    String encode() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeInt(VERSION);
                out.writeUTF(theme.name());
                out.writeInt(layers.size());
                for (Layer layer : layers) {
                    out.writeUTF(layer.name());
                }
                out.writeInt(pins.size());
                for (Pin pin : pins) {
                    out.writeUTF(pin.name());
                    out.writeDouble(pin.point().x());
                    out.writeDouble(pin.point().y());
                    out.writeUTF(pin.category().name());
                }
                out.writeDouble(layout.x());
                out.writeDouble(layout.y());
                out.writeFloat(layout.size());
                out.writeBoolean(layout.round());
                out.writeBoolean(layout.follow());
                out.writeBoolean(layout.rotate());
                out.writeBoolean(layout.autoZoom());
                out.writeDouble(layout.scale());
                out.writeDouble(layout.angle());
                List<List<Point>> strokes = journal.strokes();
                out.writeInt(strokes.size());
                for (List<Point> stroke : strokes) {
                    out.writeInt(stroke.size());
                    writePoints(out, stroke);
                }
                out.writeInt(journal.trail().size());
                writePoints(out, journal.trail());
                out.writeDouble(journal.distance());
                out.writeBoolean(journal.heat());
                out.writeBoolean(journal.tracking());
                out.writeDouble(view.scale());
                out.writeDouble(view.angle());
                out.writeByte(view.floor() == null ? Byte.MIN_VALUE : view.floor());
                out.writeUTF(view.filter() == null ? "" : view.filter().name());
            }
            String encoded = Base64.getEncoder().encodeToString(bytes.toByteArray());
            if (encoded.length() > MAX_ENCODED_BYTES) {
                throw new IllegalArgumentException("Encoded map profile exceeds 4 MiB");
            }
            return encoded;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode map profile", e);
        }
    }

    /**
     * Decodes a profile previously produced by {@link #encode()}.
     *
     * @param value Base64 encoded profile string
     * @return decoded immutable profile
     * @throws IllegalArgumentException when the input is malformed, exceeds limits or contains invalid fields
     */
    static MapProfile decode(String value) {
        try {
            return decodeInternal(value);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid map profile", e);
        }
    }

    /**
     * Builds a stable hexadecimal SHA-256 key from length-prefixed UTF-8 parts without exposing them.
     *
     * @param parts input identifiers hashed case-sensitively
     * @return lowercase 64-character hexadecimal SHA-256 digest
     * @throws IllegalArgumentException when the array or any part is null
     */
    static String key(String... parts) {
        if (parts == null) {
            throw new IllegalArgumentException("Key parts must not be null");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                if (part == null) {
                    throw new IllegalArgumentException("Key part must not be null");
                }
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update((byte) (bytes.length >>> 24));
                digest.update((byte) (bytes.length >>> 16));
                digest.update((byte) (bytes.length >>> 8));
                digest.update((byte) bytes.length);
                digest.update(bytes);
            }
            byte[] hash = digest.digest();
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(Character.forDigit((value >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static MapProfile decodeInternal(String value) throws IOException {
        if (value == null) {
            throw new IllegalArgumentException("Encoded profile must not be null");
        }
        if (value.length() > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("Encoded profile exceeds 4 MiB");
        }
        byte[] data = Base64.getDecoder().decode(value);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readInt();
            if (version != 1 && version != VERSION) {
                throw new IllegalArgumentException("Unsupported profile version: " + version);
            }
            Theme theme = parseEnum(Theme.class, in.readUTF());
            int layerCount = readCount(in, Layer.values().length, "layers");
            EnumSet<Layer> layers = EnumSet.noneOf(Layer.class);
            for (int index = 0; index < layerCount; index++) {
                Layer layer = parseEnum(Layer.class, in.readUTF());
                if (!layers.add(layer)) {
                    throw new IllegalArgumentException("Duplicate layer: " + layer.name());
                }
            }
            int pinCount = readCount(in, MAX_PINS, "pins");
            List<Pin> pins = new ArrayList<>(pinCount);
            for (int index = 0; index < pinCount; index++) {
                String name = readName(in, "Pin name");
                Point point = readPoint(in, "Pin point");
                Category category = parseEnum(Category.class, in.readUTF());
                pins.add(new Pin(name, point, category));
            }
            MiniLayout.State layout = new MiniLayout.State(
                    in.readDouble(), in.readDouble(), in.readFloat(),
                    in.readBoolean(), in.readBoolean(), in.readBoolean(), in.readBoolean(),
                    in.readDouble(), in.readDouble());
            int strokeCount = readCount(in, MAX_STROKES, "strokes");
            List<List<Point>> strokes = new ArrayList<>(strokeCount);
            for (int index = 0; index < strokeCount; index++) {
                int pointCount = readCount(in, MAX_STROKE_POINTS, "stroke points");
                List<Point> stroke = new ArrayList<>(pointCount);
                for (int pointIndex = 0; pointIndex < pointCount; pointIndex++) {
                    stroke.add(readPoint(in, "Stroke point"));
                }
                strokes.add(List.copyOf(stroke));
            }
            int trailCount = readCount(in, MAX_TRAIL_POINTS, "trail points");
            List<Point> trail = new ArrayList<>(trailCount);
            for (int index = 0; index < trailCount; index++) {
                trail.add(readPoint(in, "Trail point"));
            }
            double distance = in.readDouble();
            boolean heat = in.readBoolean();
            boolean tracking = in.readBoolean();
            View view = View.DEFAULT;
            if (version == 1) {
                layers.remove(Layer.TRAIL);
            } else {
                double scale = in.readDouble();
                double angle = in.readDouble();
                int floor = in.readByte();
                String filter = in.readUTF();
                view = new View(scale, angle, floor == Byte.MIN_VALUE ? null : floor,
                        filter.isEmpty() ? null : parseEnum(Category.class, filter));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("Trailing profile data");
            }
            return new MapProfile(theme, layers, pins, layout,
                    new MapJournal.State(strokes, trail, distance, heat, tracking), view);
        }
    }

    private static void writePoints(DataOutputStream out, List<Point> points) throws IOException {
        for (Point point : points) {
            out.writeDouble(point.x());
            out.writeDouble(point.y());
        }
    }

    private static int readCount(DataInputStream in, int max, String label) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException("Invalid " + label + " count: " + count);
        }
        return count;
    }

    private static String readName(DataInputStream in, String label) throws IOException {
        String name = in.readUTF();
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(label + " is too long");
        }
        return name;
    }

    private static Point readPoint(DataInputStream in, String label) throws IOException {
        double x = in.readDouble();
        double y = in.readDouble();
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            throw new IllegalArgumentException(label + " must be finite");
        }
        return new Point(x, y);
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String name) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown " + type.getSimpleName() + " name: " + name, e);
        }
    }

    private static List<Pin> copyPins(List<Pin> pins) {
        if (pins == null) {
            throw new IllegalArgumentException("Pins must not be null");
        }
        if (pins.size() > MAX_PINS) {
            throw new IllegalArgumentException("Too many pins: " + pins.size());
        }
        List<Pin> copy = new ArrayList<>(pins.size());
        for (Pin pin : pins) {
            if (pin == null) {
                throw new IllegalArgumentException("Pin must not be null");
            }
            if (pin.name() == null) {
                throw new IllegalArgumentException("Pin name must not be null");
            }
            if (pin.name().length() > MAX_NAME_LENGTH) {
                throw new IllegalArgumentException("Pin name is too long");
            }
            if (pin.point() == null) {
                throw new IllegalArgumentException("Pin point must not be null");
            }
            requireFinite(pin.point(), "Pin point");
            if (pin.category() == null) {
                throw new IllegalArgumentException("Pin category must not be null");
            }
            copy.add(pin);
        }
        return List.copyOf(copy);
    }

    private static MapJournal.State copyJournal(MapJournal.State journal) {
        List<List<Point>> strokes = journal.strokes();
        if (strokes == null) {
            throw new IllegalArgumentException("Strokes must not be null");
        }
        if (strokes.size() > MAX_STROKES) {
            throw new IllegalArgumentException("Too many strokes: " + strokes.size());
        }
        List<List<Point>> copiedStrokes = new ArrayList<>(strokes.size());
        for (List<Point> stroke : strokes) {
            if (stroke == null) {
                throw new IllegalArgumentException("Stroke must not be null");
            }
            if (stroke.size() > MAX_STROKE_POINTS) {
                throw new IllegalArgumentException("Stroke has too many points: " + stroke.size());
            }
            copiedStrokes.add(copyPoints(stroke, "Stroke"));
        }
        List<Point> trail = journal.trail();
        if (trail == null) {
            throw new IllegalArgumentException("Trail must not be null");
        }
        if (trail.size() > MAX_TRAIL_POINTS) {
            throw new IllegalArgumentException("Too many trail points: " + trail.size());
        }
        if (!Double.isFinite(journal.distance()) || journal.distance() < 0.0) {
            throw new IllegalArgumentException("Journal distance must be finite and non-negative");
        }
        return new MapJournal.State(List.copyOf(copiedStrokes), copyPoints(trail, "Trail"),
                journal.distance(), journal.heat(), journal.tracking());
    }

    private static List<Point> copyPoints(List<Point> points, String label) {
        List<Point> copy = new ArrayList<>(points.size());
        for (Point point : points) {
            if (point == null) {
                throw new IllegalArgumentException(label + " point must not be null");
            }
            requireFinite(point, label + " point");
            copy.add(point);
        }
        return List.copyOf(copy);
    }

    private static void requireFinite(Point point, String label) {
        if (!Double.isFinite(point.x()) || !Double.isFinite(point.y())) {
            throw new IllegalArgumentException(label + " must be finite");
        }
    }

    private static void validateLayout(MiniLayout.State layout) {
        if (!Double.isFinite(layout.x()) || layout.x() < 0.0 || layout.x() > 1.0) {
            throw new IllegalArgumentException("Layout x must be finite between 0 and 1");
        }
        if (!Double.isFinite(layout.y()) || layout.y() < 0.0 || layout.y() > 1.0) {
            throw new IllegalArgumentException("Layout y must be finite between 0 and 1");
        }
        if (!Float.isFinite(layout.size()) || layout.size() < 0f) {
            throw new IllegalArgumentException("Layout size must be finite and non-negative");
        }
        if (!Double.isFinite(layout.scale()) || layout.scale() <= 0.0) {
            throw new IllegalArgumentException("Layout scale must be finite and positive");
        }
        if (!Double.isFinite(layout.angle())) {
            throw new IllegalArgumentException("Layout angle must be finite");
        }
    }
}
