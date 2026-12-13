package com.avrix.api.data;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link DataValues} and {@link DataKey}.
 */
@DisplayName("Data Values")
class DataValuesTest {

    private static Stream<Object> supportedValues() {
        return Stream.<Object>of(
                "",
                "plain text",
                "tag: with colon",
                "ключ",
                true,
                false,
                Integer.MIN_VALUE,
                Integer.MAX_VALUE,
                Long.MIN_VALUE,
                Long.MAX_VALUE,
                -0.0f,
                Float.MIN_VALUE,
                Float.MAX_VALUE,
                -0.0d,
                Double.MIN_VALUE,
                Double.MAX_VALUE,
                UUID.fromString("123e4567-e89b-12d3-a456-426614174000"));
    }

    @ParameterizedTest
    @MethodSource("supportedValues")
    @DisplayName("Should losslessly round-trip every supported value")
    void shouldRoundTripSupportedValues(Object value) {
        String encoded = DataValues.encode(value);

        assertThat(encoded.charAt(1)).isEqualTo(':');
        assertThat(encoded.charAt(0)).isBetween('a', 'z');
        assertThat(DataValues.decode(encoded)).isEqualTo(value);
    }

    @Test
    @DisplayName("Should encode values with a type tag and preserve Long extremes")
    void shouldEncodeWithTypeTagAndPreserveLongExtremes() {
        assertThat(DataValues.encode("text")).isEqualTo("s:text");
        assertThat(DataValues.encode(true)).isEqualTo("b:true");
        assertThat(DataValues.encode(-5)).isEqualTo("i:-5");
        assertThat(DataValues.encode(Long.MIN_VALUE)).isEqualTo("l:-9223372036854775808");
        assertThat(DataValues.encode(Long.MAX_VALUE)).isEqualTo("l:9223372036854775807");
        assertThat(DataValues.encode(1.5f)).isEqualTo("f:1.5");
        assertThat(DataValues.encode(1.5d)).isEqualTo("d:1.5");

        UUID id = UUID.randomUUID();
        assertThat(DataValues.encode(id)).isEqualTo("u:" + id);
        assertThat(DataValues.decode("l:-9223372036854775808")).isEqualTo(Long.MIN_VALUE);
        assertThat(DataValues.decode("l:9223372036854775807")).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    @DisplayName("Should reject null, unsupported, and non-finite values")
    void shouldRejectInvalidValues() {
        assertThatThrownBy(() -> DataValues.validate(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> DataValues.validate(new Object()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validate((short) 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validate(Float.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validate(Float.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validate(Double.NEGATIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should return validated values unchanged")
    void shouldReturnValidatedValuesUnchanged() {
        String text = "text";
        UUID id = UUID.randomUUID();

        assertThat(DataValues.validate(text)).isSameAs(text);
        assertThat(DataValues.validate(id)).isSameAs(id);
    }

    @Test
    @DisplayName("Should reject primitive and unsupported value types")
    void shouldRejectUnsupportedTypes() {
        assertThatThrownBy(() -> DataValues.validateType(int.class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validateType(Number.class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validateType(Object.class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.validateType(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should cast values only to their exact supported type")
    void shouldCastStrictly() {
        assertThat(DataValues.cast(Integer.class, 42)).isEqualTo(42);
        assertThat(DataValues.cast(String.class, "value")).isEqualTo("value");

        assertThatThrownBy(() -> DataValues.cast(Long.class, 42))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.cast(String.class, 42))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.cast(Object.class, "value"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.cast(int.class, 42))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.cast(String.class, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should reject values that cannot be encoded")
    void shouldRejectUnencodableValues() {
        assertThatThrownBy(() -> DataValues.encode(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> DataValues.encode(Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.encode(new Object()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should reject malformed encoded values")
    void shouldRejectMalformedEncodedValues() {
        assertThatThrownBy(() -> DataValues.decode(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> DataValues.decode(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("s"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("svalue"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("z:value"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("b:yes"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("i:not-a-number"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("l:1.5"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("f:Infinity"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("d:NaN"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataValues.decode("u:not-a-uuid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Nested
    @DisplayName("Data Key")
    class DataKeyValidation {

        @Test
        @DisplayName("Should create a key for a supported type")
        void shouldCreateKey() {
            DataKey<String> key = DataKey.of("plugin.value", String.class);

            assertThat(key.name()).isEqualTo("plugin.value");
            assertThat(key.type()).isEqualTo(String.class);
        }

        @Test
        @DisplayName("Should accept a name of exactly 256 characters unchanged")
        void shouldAcceptMaximumNameLength() {
            String name = "a".repeat(256);

            assertThat(DataKey.validateName(name)).isSameAs(name);
            assertThat(DataKey.of(name, Boolean.class).name()).isEqualTo(name);
        }

        @Test
        @DisplayName("Should reject blank, too long, null, and unsupported keys")
        void shouldRejectInvalidKeys() {
            assertThatThrownBy(() -> DataKey.validateName(""))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> DataKey.validateName("   "))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> DataKey.validateName("a".repeat(257)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> DataKey.validateName(null))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> DataKey.of("name", int.class))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> DataKey.of("name", Object.class))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new DataKey<String>(null, String.class))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new DataKey<String>("name", null))
                    .isInstanceOf(NullPointerException.class);
        }
    }
}
