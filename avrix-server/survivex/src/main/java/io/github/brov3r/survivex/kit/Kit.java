package io.github.brov3r.survivex.kit;

import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable kit definition parsed from the {@code kits} configuration section or created from
 * runtime world data.
 * <p>
 * A definition carries the permission required to claim it, the cooldown and use
 * limits, the delivered item types, and an optional availability window.
 */
final class Kit {

    static final int MAX_ITEM_COUNT = 100;

    private final String id;
    private final String permission;
    private final int cooldownSeconds;
    private final int maxUses;
    private final Map<String, Integer> items;
    private final Instant availableFrom;
    private final Instant availableUntil;

    private Kit(String id, String permission, int cooldownSeconds, int maxUses,
                Map<String, Integer> items, Instant availableFrom, Instant availableUntil) {
        this.id = id;
        this.permission = permission;
        this.cooldownSeconds = cooldownSeconds;
        this.maxUses = maxUses;
        this.items = items;
        this.availableFrom = availableFrom;
        this.availableUntil = availableUntil;
    }

    /**
     * Parses and validates one kit definition.
     *
     * @param id   kit identifier; normalized with {@link #canonicalId(String)}
     * @param node configuration node that contains the kit fields
     * @return validated immutable kit definition
     * @throws NullPointerException     if {@code id} or {@code node} is {@code null}
     * @throws IllegalArgumentException if the identifier is blank or any field is invalid
     */
    static Kit parse(String id, CommentedConfigurationNode node) {
        Objects.requireNonNull(node, "Kit node cannot be null");
        String canonicalId = canonicalId(id);
        if (canonicalId.isEmpty()) {
            throw new IllegalArgumentException("Kit id cannot be blank");
        }
        if (!node.isMap()) {
            throw new IllegalArgumentException("Kit '" + canonicalId + "' must be a mapping");
        }
        String permission = readPermission(node.node("permission"), canonicalId);
        int cooldownSeconds = readNonNegative(node.node("cooldown-seconds"), "cooldown-seconds", canonicalId);
        int maxUses = readNonNegative(node.node("max-uses"), "max-uses", canonicalId);
        Map<String, Integer> items = readItems(node.node("items"), canonicalId);
        Instant availableFrom = readInstant(node.node("available-from"), "available-from", canonicalId);
        Instant availableUntil = readInstant(node.node("available-until"), "available-until", canonicalId);
        if (availableFrom != null && availableUntil != null && !availableFrom.isBefore(availableUntil)) {
            throw new IllegalArgumentException("Kit '" + canonicalId + "' has an empty availability window");
        }
        return new Kit(canonicalId, permission, cooldownSeconds, maxUses, items,
                availableFrom, availableUntil);
    }

    /**
     * Creates a kit definition from already parsed values without a configuration node.
     * <p>
     * The identifier is canonicalized and the permission and item rules are the same as for
     * {@link #parse(String, CommentedConfigurationNode)}. Kit availability bounds stay open.
     *
     * @param id              kit identifier; normalized with {@link #canonicalId(String)}
     * @param permission      permission node required to claim the kit, or an empty string for a
     *                        public kit
     * @param cooldownSeconds cooldown between two claims, must not be negative
     * @param maxUses         maximum claims per player, or {@code 0} for unlimited use
     * @param items           item full type to count mapping
     * @return validated immutable kit definition
     * @throws NullPointerException     if {@code id}, {@code permission} or {@code items} is
     *                                  {@code null} or an item count is {@code null}
     * @throws IllegalArgumentException if the identifier is blank or any field is invalid
     */
    static Kit create(String id, String permission, int cooldownSeconds, int maxUses,
                      Map<String, Integer> items) {
        Objects.requireNonNull(permission, "Kit permission cannot be null");
        String canonicalId = canonicalId(id);
        if (canonicalId.isEmpty()) {
            throw new IllegalArgumentException("Kit id cannot be blank");
        }
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("Kit '" + canonicalId + "' cooldown-seconds must be non-negative");
        }
        if (maxUses < 0) {
            throw new IllegalArgumentException("Kit '" + canonicalId + "' max-uses must be non-negative");
        }
        String validatedPermission = validatePermission(permission, canonicalId);
        Map<String, Integer> validatedItems = validateItems(items, canonicalId);
        return new Kit(canonicalId, validatedPermission, cooldownSeconds, maxUses, validatedItems,
                null, null);
    }

    /**
     * Normalizes a kit identifier to the lowercase form used as a configuration key.
     *
     * @param id raw kit identifier
     * @return trimmed identifier in {@link Locale#ROOT} lowercase
     * @throws NullPointerException if {@code id} is {@code null}
     */
    static String canonicalId(String id) {
        return Objects.requireNonNull(id, "Kit id cannot be null").strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the canonical kit identifier.
     *
     * @return normalized identifier used in configuration and claim storage
     */
    String id() {
        return id;
    }

    /**
     * Returns the permission required to claim the kit.
     *
     * @return permission string, or an empty string when the kit is public
     */
    String permission() {
        return permission;
    }

    /**
     * Returns the cooldown between two claims.
     *
     * @return cooldown in seconds, or {@code 0} when the kit has no cooldown
     */
    int cooldownSeconds() {
        return cooldownSeconds;
    }

    /**
     * Returns the maximum number of claims allowed per player.
     *
     * @return maximum uses, or {@code 0} when the kit is unlimited
     */
    int maxUses() {
        return maxUses;
    }

    /**
     * Returns the items delivered by one claim.
     *
     * @return unmodifiable item full type to count mapping in configuration order
     */
    Map<String, Integer> items() {
        return items;
    }

    /**
     * Returns the inclusive start of the availability window.
     *
     * @return first instant when the kit may be claimed, or {@code null} when unbounded
     */
    Instant availableFrom() {
        return availableFrom;
    }

    /**
     * Returns the exclusive end of the availability window.
     *
     * @return instant when the kit stops being claimable, or {@code null} when unbounded
     */
    Instant availableUntil() {
        return availableUntil;
    }

    /**
     * Checks whether the kit may be claimed at the given moment.
     *
     * @param moment point in time to test
     * @return {@code true} when the moment is inside the configured window
     * @throws NullPointerException if {@code moment} is {@code null}
     */
    boolean availableAt(Instant moment) {
        Objects.requireNonNull(moment, "Moment cannot be null");
        boolean started = availableFrom == null || !moment.isBefore(availableFrom);
        boolean notEnded = availableUntil == null || moment.isBefore(availableUntil);
        return started && notEnded;
    }

    private static String readPermission(CommentedConfigurationNode node, String kitId) {
        Object raw = node.raw();
        if (raw == null) {
            return "";
        }
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("Kit '" + kitId + "' permission must be a string");
        }
        return validatePermission(text, kitId);
    }

    private static String validatePermission(String permission, String kitId) {
        if (permission.isEmpty()) {
            return "";
        }
        String value = permission.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Kit '" + kitId + "' permission cannot be blank");
        }
        if (containsWhitespace(value)) {
            throw new IllegalArgumentException("Kit '" + kitId + "' permission cannot contain whitespace");
        }
        return value;
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static int readNonNegative(CommentedConfigurationNode node, String field, String kitId) {
        Object raw = node.raw();
        if (raw == null) {
            return 0;
        }
        long value = integral(raw, field, kitId);
        if (value < 0 || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Kit '" + kitId + "' " + field + " must be non-negative");
        }
        return (int) value;
    }

    private static Map<String, Integer> readItems(CommentedConfigurationNode node, String kitId) {
        if (!node.isMap()) {
            throw new IllegalArgumentException("Kit '" + kitId + "' must define an items mapping");
        }
        Map<String, Integer> items = new LinkedHashMap<>();
        int total = 0;
        for (Map.Entry<Object, ? extends CommentedConfigurationNode> entry : node.childrenMap().entrySet()) {
            String type = String.valueOf(entry.getKey()).strip();
            if (type.isEmpty() || !type.contains(".")) {
                throw new IllegalArgumentException("Kit '" + kitId + "' item type '" + type
                        + "' must be a full type");
            }
            long count = integral(entry.getValue().raw(), "item count of '" + type + "'", kitId);
            if (count < 1 || count > MAX_ITEM_COUNT) {
                throw new IllegalArgumentException("Kit '" + kitId + "' item count of '" + type
                        + "' must be between 1 and " + MAX_ITEM_COUNT);
            }
            total += (int) count;
            if (total > MAX_ITEM_COUNT) {
                throw new IllegalArgumentException("Kit '" + kitId + "' exceeds " + MAX_ITEM_COUNT + " items");
            }
            if (items.putIfAbsent(type, (int) count) != null) {
                throw new IllegalArgumentException("Kit '" + kitId + "' repeats item type '" + type + "'");
            }
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Kit '" + kitId + "' must define at least one item");
        }
        return Collections.unmodifiableMap(items);
    }

    private static Map<String, Integer> validateItems(Map<String, Integer> items, String kitId) {
        Objects.requireNonNull(items, "Kit items cannot be null");
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Kit '" + kitId + "' must define at least one item");
        }
        Map<String, Integer> validated = new LinkedHashMap<>();
        int total = 0;
        for (Map.Entry<String, Integer> entry : items.entrySet()) {
            String type = entry.getKey() == null ? "" : entry.getKey().strip();
            if (type.isEmpty() || !type.contains(".")) {
                throw new IllegalArgumentException("Kit '" + kitId + "' item type '" + type
                        + "' must be a full type");
            }
            Integer rawCount = entry.getValue();
            if (rawCount == null) {
                throw new NullPointerException("Kit '" + kitId + "' item count of '" + type
                        + "' cannot be null");
            }
            int count = rawCount;
            if (count < 1 || count > MAX_ITEM_COUNT) {
                throw new IllegalArgumentException("Kit '" + kitId + "' item count of '" + type
                        + "' must be between 1 and " + MAX_ITEM_COUNT);
            }
            total += count;
            if (total > MAX_ITEM_COUNT) {
                throw new IllegalArgumentException("Kit '" + kitId + "' exceeds " + MAX_ITEM_COUNT + " items");
            }
            if (validated.putIfAbsent(type, count) != null) {
                throw new IllegalArgumentException("Kit '" + kitId + "' repeats item type '" + type + "'");
            }
        }
        return Collections.unmodifiableMap(validated);
    }

    private static Instant readInstant(CommentedConfigurationNode node, String field, String kitId) {
        Object raw = node.raw();
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("Kit '" + kitId + "' " + field
                    + " must be an ISO-8601 timestamp");
        }
        String value = text.strip();
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ex) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignored) {
                throw new IllegalArgumentException("Kit '" + kitId + "' " + field
                        + " is not an ISO-8601 timestamp: " + value, ex);
            }
        }
    }

    private static long integral(Object raw, String description, String kitId) {
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException("Kit '" + kitId + "' " + description + " must be an integer");
        }
        double value = number.doubleValue();
        long integral = number.longValue();
        if (Double.isNaN(value) || Double.isInfinite(value) || value != (double) integral) {
            throw new IllegalArgumentException("Kit '" + kitId + "' " + description + " must be an integer");
        }
        return integral;
    }
}
