package com.avrix.api.data;

import java.util.Objects;

/**
 * Immutable typed key for a single persistent data value.
 * <p>
 * The name must not be blank and must not exceed 256 characters. The type must be a supported value
 * type accepted by {@link DataValues#validateType(Class)}. Keys use the record-generated equality
 * and hash code.
 *
 * @param <T>  Java type of the stored value
 * @param name non-blank key name of at most 256 characters
 * @param type supported value type of the key
 */
public record DataKey<T>(String name, Class<T> type) {

    private static final int MAX_NAME_LENGTH = 256;

    /**
     * Validates the key name and value type.
     *
     * @throws NullPointerException     if {@code name} or {@code type} is null
     * @throws IllegalArgumentException if the name is blank, exceeds 256 characters, or the type is
     *                                  primitive or unsupported
     */
    public DataKey {
        name = validateName(name);
        DataValues.validateType(type);
    }

    /**
     * Creates a validated key.
     *
     * @param name non-blank key name of at most 256 characters
     * @param type supported value type of the key
     * @param <T>  Java type of the stored value
     * @return key with the given name and type
     * @throws NullPointerException     if {@code name} or {@code type} is null
     * @throws IllegalArgumentException if the name is blank, exceeds 256 characters, or the type is
     *                                  primitive or unsupported
     */
    public static <T> DataKey<T> of(String name, Class<T> type) {
        return new DataKey<>(name, type);
    }

    /**
     * Validates a key name.
     * <p>
     * A valid name is not blank and does not exceed 256 characters. The returned value is the original
     * string, without trimming or other normalization.
     *
     * @param name key name to validate
     * @return the given name unchanged
     * @throws NullPointerException     if {@code name} is null
     * @throws IllegalArgumentException if the name is blank or longer than 256 characters
     */
    public static String validateName(String name) {
        Objects.requireNonNull(name, "Data key name cannot be null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Data key name cannot be blank");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Data key name cannot exceed " + MAX_NAME_LENGTH
                    + " characters but was " + name.length());
        }
        return name;
    }
}
