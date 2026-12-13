package com.avrix.api.regions;

import com.avrix.api.data.DataValues;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Encodes regions into a deterministic, versioned binary payload and restores them.
 *
 * <p>The format uses fixed-width big-endian primitives, UTF-8 strings prefixed with their byte
 * length and {@link DataValues} text for every data value. Data entries are written in ascending
 * key order, so equal regions produce identical bytes. Java serialization is not used.</p>
 *
 * <p>Decoding validates the format version, every declared length, the UTF-8 content and the shape
 * tag. Truncated, malformed and trailing data are rejected before an invalid region is returned.
 * Declared lengths are checked against the remaining payload, so decoding never allocates a buffer
 * larger than the input allows.</p>
 */
final class RegionCodec {

    private static final int FORMAT_VERSION = 1;
    private static final byte CUBOID = 1;
    private static final byte CYLINDER = 2;
    private static final byte POLYGON = 3;
    private static final int POINT_BYTES = Float.BYTES * 2;
    private static final int ENTRY_BYTES = Integer.BYTES * 2;
    private static final int INITIAL_CAPACITY = 256;

    /**
     * Prevents instantiation of the codec utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private RegionCodec() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Encodes a region into a deterministic binary payload.
     *
     * @param region region to encode
     * @return versioned payload that {@link #decode(byte[])} restores
     * @throws NullPointerException     if the region or one of its required components is null
     * @throws IllegalArgumentException if a data value is not supported by {@link DataValues}
     * @throws IllegalStateException    if writing the in-memory payload fails
     */
    static byte[] encode(Region region) {
        Objects.requireNonNull(region, "region");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeInt(FORMAT_VERSION);
            writeString(output, region.world());
            writeString(output, region.id());
            writeShape(output, region.shape());
            output.writeInt(region.priority());
            writeData(output, region.data());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode region payload", e);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes a payload produced by {@link #encode(Region)}.
     *
     * @param payload encoded region payload
     * @return decoded region
     * @throws NullPointerException     if {@code payload} is null
     * @throws IllegalArgumentException if the payload is truncated, malformed, uses an unknown
     *                                  version or shape, contains invalid UTF-8 or trailing bytes,
     *                                  or holds an unsupported data value
     */
    static Region decode(byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        Reader input = new Reader(payload);
        int version = input.readInt("format version");
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported region payload version " + version
                    + ", expected " + FORMAT_VERSION);
        }
        String world = input.readString("world");
        String id = input.readString("id");
        RegionShape shape = readShape(input);
        int priority = input.readInt("priority");
        Map<String, Object> data = readData(input);
        if (input.remaining() != 0) {
            throw new IllegalArgumentException("Region payload has " + input.remaining()
                    + " trailing byte(s)");
        }
        return new Region(world, id, shape, priority, data);
    }

    private static void writeShape(DataOutputStream output, RegionShape shape) throws IOException {
        Objects.requireNonNull(shape, "region.shape");
        if (shape instanceof Cuboid cuboid) {
            output.writeByte(CUBOID);
            output.writeFloat(cuboid.minX());
            output.writeFloat(cuboid.minY());
            output.writeFloat(cuboid.minZ());
            output.writeFloat(cuboid.maxX());
            output.writeFloat(cuboid.maxY());
            output.writeFloat(cuboid.maxZ());
        } else if (shape instanceof Cylinder cylinder) {
            output.writeByte(CYLINDER);
            output.writeFloat(cylinder.centerX());
            output.writeFloat(cylinder.centerY());
            output.writeFloat(cylinder.radius());
            output.writeFloat(cylinder.minZ());
            output.writeFloat(cylinder.maxZ());
        } else if (shape instanceof Polygon polygon) {
            output.writeByte(POLYGON);
            List<Point> points = Objects.requireNonNull(polygon.points(), "polygon.points");
            output.writeInt(points.size());
            for (Point point : points) {
                Objects.requireNonNull(point, "polygon point");
                output.writeFloat(point.x());
                output.writeFloat(point.y());
            }
            output.writeFloat(polygon.minZ());
            output.writeFloat(polygon.maxZ());
        } else {
            throw new IllegalArgumentException("Unsupported region shape: "
                    + shape.getClass().getName());
        }
    }

    private static void writeData(DataOutputStream output, Map<String, Object> data) throws IOException {
        Objects.requireNonNull(data, "region.data");
        TreeMap<String, Object> ordered = new TreeMap<>(data);
        output.writeInt(ordered.size());
        for (Map.Entry<String, Object> entry : ordered.entrySet()) {
            writeString(output, entry.getKey());
            writeString(output, DataValues.encode(entry.getValue()));
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        Objects.requireNonNull(value, "region text");
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private static RegionShape readShape(Reader input) {
        byte type = input.readByte("shape type");
        return switch (type) {
            case CUBOID -> new Cuboid(
                    input.readFloat("cuboid minX"),
                    input.readFloat("cuboid minY"),
                    input.readFloat("cuboid minZ"),
                    input.readFloat("cuboid maxX"),
                    input.readFloat("cuboid maxY"),
                    input.readFloat("cuboid maxZ"));
            case CYLINDER -> new Cylinder(
                    input.readFloat("cylinder centerX"),
                    input.readFloat("cylinder centerY"),
                    input.readFloat("cylinder radius"),
                    input.readFloat("cylinder minZ"),
                    input.readFloat("cylinder maxZ"));
            case POLYGON -> readPolygon(input);
            default -> throw new IllegalArgumentException("Unknown region shape type: " + type);
        };
    }

    private static RegionShape readPolygon(Reader input) {
        int count = readCount(input, "polygon point count", POINT_BYTES);
        List<Point> points = new ArrayList<>(Math.min(count, INITIAL_CAPACITY));
        for (int index = 0; index < count; index++) {
            points.add(new Point(
                    input.readFloat("polygon point x"),
                    input.readFloat("polygon point y")));
        }
        float minZ = input.readFloat("polygon minZ");
        float maxZ = input.readFloat("polygon maxZ");
        return new Polygon(points, minZ, maxZ);
    }

    private static Map<String, Object> readData(Reader input) {
        int count = readCount(input, "data entry count", ENTRY_BYTES);
        Map<String, Object> data = new LinkedHashMap<>(Math.min(count, INITIAL_CAPACITY));
        for (int index = 0; index < count; index++) {
            String key = input.readString("data key");
            String encoded = input.readString("data value for key '" + key + "'");
            Object value;
            try {
                value = DataValues.decode(encoded);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                        "Invalid encoded value for region data key '" + key + "'", e);
            }
            if (data.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Duplicate region data key: " + key);
            }
        }
        return data;
    }

    private static int readCount(Reader input, String field, int minimumEntryBytes) {
        int count = input.readInt(field);
        if (count < 0) {
            throw new IllegalArgumentException("Region payload has a negative " + field + ": " + count);
        }
        if (count > input.remaining() / minimumEntryBytes) {
            throw new IllegalArgumentException("Region payload declares " + count + " " + field
                    + " but only " + input.remaining() + " byte(s) remain");
        }
        return count;
    }

    /**
     * Bounds-checked reader over the payload bytes.
     */
    private static final class Reader {

        private final byte[] payload;
        private int offset;

        private Reader(byte[] payload) {
            this.payload = payload;
        }

        private int remaining() {
            return payload.length - offset;
        }

        private byte readByte(String field) {
            require(Byte.BYTES, field);
            return payload[offset++];
        }

        private int readInt(String field) {
            require(Integer.BYTES, field);
            int value = (payload[offset] & 0xFF) << 24
                    | (payload[offset + 1] & 0xFF) << 16
                    | (payload[offset + 2] & 0xFF) << 8
                    | payload[offset + 3] & 0xFF;
            offset += Integer.BYTES;
            return value;
        }

        private float readFloat(String field) {
            return Float.intBitsToFloat(readInt(field));
        }

        private String readString(String field) {
            int length = readInt(field + " length");
            if (length < 0) {
                throw new IllegalArgumentException("Region payload has a negative length for "
                        + field + ": " + length);
            }
            require(length, field);
            String value;
            try {
                value = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(payload, offset, length))
                        .toString();
            } catch (CharacterCodingException e) {
                throw new IllegalArgumentException(
                        "Region payload field '" + field + "' is not valid UTF-8", e);
            }
            offset += length;
            return value;
        }

        private void require(int count, String field) {
            if (count > remaining()) {
                throw new IllegalArgumentException("Region payload is truncated while reading "
                        + field + ": needs " + count + " byte(s) but has " + remaining());
            }
        }
    }
}
