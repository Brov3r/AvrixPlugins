package com.avrix.api.regions;

import com.avrix.api.data.DataKey;
import com.avrix.api.data.DataValues;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable named area inside one world.
 *
 * <p>The identifier is unique within its world. A higher priority means the region is returned
 * first by spatial queries. Attached data is copied and validated with {@link DataKey} and
 * {@link DataValues}, so it can be persisted without an arbitrary object-serialization format.</p>
 *
 * @param world    world the region belongs to, never blank
 * @param id       identifier unique inside the world, never blank
 * @param shape    geometric area of the region, never null
 * @param priority ordering weight; higher values are returned first
 * @param data     immutable attached values, never null
 */
public record Region(String world, String id, RegionShape shape, int priority, Map<String, Object> data) {

    /**
     * Validates the components and takes an immutable copy of the attached data.
     *
     * @param world    world the region belongs to
     * @param id       identifier unique inside the world
     * @param shape    geometric area of the region
     * @param priority ordering weight; higher values are returned first
     * @param data     attached values to validate and copy
     * @throws NullPointerException     if the world, identifier, shape or data map is null, or a data
     *                                  key/value is null
     * @throws IllegalArgumentException if the world or identifier is blank, a data key is blank or
     *                                  longer than 256 characters, or a data value is not a supported
     *                                  persistent value
     */
    public Region {
        world = requireText(world, "world");
        id = requireText(id, "id");
        shape = Objects.requireNonNull(shape, "shape");
        data = copyData(data);
    }

    /**
     * Creates a region without attached data.
     *
     * @param world    world the region belongs to
     * @param id       identifier unique inside the world
     * @param shape    geometric area of the region
     * @param priority ordering weight; higher values are returned first
     * @throws NullPointerException     if the world, identifier or shape is null
     * @throws IllegalArgumentException if the world or identifier is blank
     */
    public Region(String world, String id, RegionShape shape, int priority) {
        this(world, id, shape, priority, Map.of());
    }

    /**
     * Returns a copy of this region with one added or replaced attached value.
     * <p>
     * The original region is unchanged. The value must match the key's declared type.
     *
     * @param key   typed data key
     * @param value value to store
     * @param <T>   Java type of the stored value
     * @return new region with the updated data map
     * @throws NullPointerException     if {@code key} or {@code value} is null
     * @throws IllegalArgumentException if the value type does not match the key or is not supported
     */
    public <T> Region withData(DataKey<T> key, T value) {
        Objects.requireNonNull(key, "key");
        DataValues.cast(key.type(), value);
        Map<String, Object> updated = new LinkedHashMap<>(data);
        updated.put(key.name(), value);
        return new Region(world, id, shape, priority, updated);
    }

    /**
     * Returns the value stored under the key, cast to the type declared by the key.
     * <p>
     * A missing key or a stored value of another type yields the fallback; no conversion is performed.
     *
     * @param key      typed key to read
     * @param fallback value returned when the key is absent or the stored value is incompatible
     * @param <T>      value type declared by the key
     * @return the stored value, or {@code fallback} when it is absent or incompatible
     * @throws NullPointerException if {@code key} is null
     */
    public <T> T get(DataKey<T> key, T fallback) {
        Objects.requireNonNull(key, "key");
        Object value = data.get(key.name());
        Class<T> type = key.type();
        return type.isInstance(value) ? type.cast(value) : fallback;
    }

    /**
     * Reports whether a point lies inside this region's shape.
     *
     * @param x horizontal X coordinate
     * @param y horizontal Y coordinate
     * @param z vertical floor coordinate
     * @return {@code true} when the point is inside or on the boundary of the shape
     */
    public boolean contains(float x, float y, float z) {
        return shape.contains(x, y, z);
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name + " cannot be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " cannot be blank");
        }
        return value;
    }

    private static Map<String, Object> copyData(Map<String, Object> data) {
        Objects.requireNonNull(data, "data");
        if (data.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(data.size());
        for (Map.Entry<String, Object> entry : data.entrySet()) {
            copy.put(DataKey.validateName(entry.getKey()), DataValues.validate(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }
}
