package com.avrix.api.data;

import java.util.Objects;
import java.util.UUID;

/**
 * Validates, encodes, decodes and casts persistent plugin data values.
 * <p>
 * Supported values are {@link String}, {@link Boolean}, {@link Integer}, {@link Long}, {@link Float},
 * {@link Double} and {@link UUID}. Floating-point values must be finite. Encoding uses a single
 * ASCII type tag, a colon and the textual value; decoding is lossless and never uses Java
 * serialization.
 */
public final class DataValues {

    private DataValues() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Validates that a value can be stored as persistent plugin data.
     * <p>
     * Supported values are strings, booleans, integers, longs, finite floats, finite doubles and
     * UUIDs. The returned value is the original object, unchanged.
     *
     * @param value value to validate
     * @return the given value unchanged
     * @throws NullPointerException     if {@code value} is null
     * @throws IllegalArgumentException if the value type is unsupported or a numeric value is not finite
     */
    public static Object validate(Object value) {
        Objects.requireNonNull(value, "Data value cannot be null");
        validateType(value.getClass());
        if ((value instanceof Float floatValue && !Float.isFinite(floatValue))
                || (value instanceof Double doubleValue && !Double.isFinite(doubleValue))) {
            throw new IllegalArgumentException("Data value must be finite but was " + value);
        }
        return value;
    }

    /**
     * Encodes a value as a type tag, a colon and the textual value.
     *
     * @param value value to encode
     * @return encoded value that {@link #decode(String)} restores
     * @throws NullPointerException     if {@code value} is null
     * @throws IllegalArgumentException if the value type is unsupported or a numeric value is not finite
     */
    public static String encode(Object value) {
        validate(value);
        if (value instanceof String text) {
            return "s:" + text;
        }
        if (value instanceof Boolean bool) {
            return "b:" + bool;
        }
        if (value instanceof Integer number) {
            return "i:" + number;
        }
        if (value instanceof Long number) {
            return "l:" + number;
        }
        if (value instanceof Float number) {
            return "f:" + number;
        }
        if (value instanceof Double number) {
            return "d:" + number;
        }
        return "u:" + (UUID) value;
    }

    /**
     * Decodes a value produced by {@link #encode(Object)}.
     * <p>
     * Exactly one ASCII type tag followed by a colon is required. String payloads may be empty and may
     * contain any character, including colons.
     *
     * @param encoded encoded value
     * @return decoded value
     * @throws NullPointerException     if {@code encoded} is null
     * @throws IllegalArgumentException if the tag is missing or unknown, or the payload is invalid
     */
    public static Object decode(String encoded) {
        Objects.requireNonNull(encoded, "Encoded data value cannot be null");
        if (encoded.length() < 2 || encoded.charAt(1) != ':') {
            throw new IllegalArgumentException("Encoded data value must start with a type tag and ':' but was "
                    + encoded);
        }
        String text = encoded.substring(2);
        Object value = switch (encoded.charAt(0)) {
            case 's' -> text;
            case 'b' -> parseBoolean(text);
            case 'i' -> Integer.parseInt(text);
            case 'l' -> Long.parseLong(text);
            case 'f' -> Float.parseFloat(text);
            case 'd' -> Double.parseDouble(text);
            case 'u' -> UUID.fromString(text);
            default -> throw new IllegalArgumentException("Unknown data value type tag: " + encoded.charAt(0));
        };
        return validate(value);
    }

    /**
     * Casts a value to a supported type.
     * <p>
     * The cast is strict: the value must already be an instance of the requested type. No numeric
     * widening, narrowing or string conversion is performed.
     *
     * @param type  supported value type to cast to
     * @param value value to cast
     * @param <T>   requested value type
     * @return the same value typed as {@code T}
     * @throws NullPointerException     if {@code type} or {@code value} is null
     * @throws IllegalArgumentException if the type is primitive or unsupported, or the value is not an
     *                                  instance of the requested type
     */
    public static <T> T cast(Class<T> type, Object value) {
        validateType(type);
        validate(value);
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("Data value of type " + value.getClass().getName()
                    + " cannot be cast to " + type.getName());
        }
        return type.cast(value);
    }

    /**
     * Validates that a class is a supported value type.
     * <p>
     * Supported types are {@link String}, {@link Boolean}, {@link Integer}, {@link Long},
     * {@link Float}, {@link Double} and {@link UUID}. Primitive classes are always rejected; use the
     * corresponding wrapper class instead.
     *
     * @param type class to validate
     * @throws NullPointerException     if {@code type} is null
     * @throws IllegalArgumentException if the class is primitive or unsupported
     */
    public static void validateType(Class<?> type) {
        Objects.requireNonNull(type, "Data value type cannot be null");
        if (type.isPrimitive()) {
            throw new IllegalArgumentException("Data value type cannot be primitive: " + type.getName());
        }
        if (type != String.class && type != Boolean.class && type != Integer.class
                && type != Long.class && type != Float.class && type != Double.class
                && type != UUID.class) {
            throw new IllegalArgumentException("Unsupported data value type: " + type.getName());
        }
    }

    private static boolean parseBoolean(String text) {
        if ("true".equals(text)) {
            return true;
        }
        if ("false".equals(text)) {
            return false;
        }
        throw new IllegalArgumentException("Encoded boolean must be 'true' or 'false' but was " + text);
    }
}
