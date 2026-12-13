package io.github.brov3r.survivex.reward;

import io.github.brov3r.survivex.kit.Reward;
import io.github.brov3r.survivex.kit.RewardEvents;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable promotional code definition parsed from the {@code promo-codes} section.
 * <p>
 * A definition carries an optional reward, the event published on a successful redemption, the
 * use limits and an optional availability window. A code without a reward is event-only and is
 * consumed only when its event has at least one listener.
 */
final class PromoCode {

    /**
     * Event name used when a code does not configure its own event.
     * <p>
     * The default is the fixed {@link RewardEvents#PROMO_REDEEMED} reward event. The {@code event}
     * setting only supplements this default for codes that need an extra notification; it never
     * redefines the fixed name.
     */
    static final String DEFAULT_EVENT = RewardEvents.PROMO_REDEEMED;

    private static final Set<String> RESERVED_EVENTS = Set.of(
            RewardEvents.KIT_CLAIMED,
            RewardEvents.DAILY_CLAIMED,
            RewardEvents.REFERRAL_BOUND,
            RewardEvents.REFERRAL_INVITER_CLAIMED,
            RewardEvents.REFERRAL_INVITEE_CLAIMED);

    private final String id;
    private final String configuredId;
    private final Reward reward;
    private final String event;
    private final int maxUses;
    private final int maxUsesPerAccount;
    private final Instant availableFrom;
    private final Instant availableUntil;
    private final String rewardType;
    private final String rewardValue;
    private final int rewardDurationSeconds;

    private PromoCode(String id, String configuredId, Reward reward, String event, int maxUses,
                      int maxUsesPerAccount, Instant availableFrom, Instant availableUntil,
                      String rewardType, String rewardValue, int rewardDurationSeconds) {
        this.id = id;
        this.configuredId = configuredId;
        this.reward = reward;
        this.event = event;
        this.maxUses = maxUses;
        this.maxUsesPerAccount = maxUsesPerAccount;
        this.availableFrom = availableFrom;
        this.availableUntil = availableUntil;
        this.rewardType = rewardType;
        this.rewardValue = rewardValue;
        this.rewardDurationSeconds = rewardDurationSeconds;
    }

    /**
     * Parses and validates one promotional code definition.
     *
     * @param id   code identifier; surrounding whitespace is stripped and the original spelling
     *             is retained for published events
     * @param node configuration node that contains the code fields
     * @return validated immutable code definition
     * @throws NullPointerException     if {@code id} or {@code node} is {@code null}
     * @throws IllegalArgumentException if the identifier is blank or contains whitespace, the node
     *                                  is not a mapping, or any field is invalid
     */
    static PromoCode parse(String id, CommentedConfigurationNode node) {
        Objects.requireNonNull(node, "Promo code node cannot be null");
        String configuredId = Objects.requireNonNull(id, "Promo code id cannot be null").strip();
        String canonicalId = canonicalId(configuredId);
        if (canonicalId.isEmpty()) {
            throw new IllegalArgumentException("Promo code id cannot be blank");
        }
        if (containsWhitespace(canonicalId)) {
            throw new IllegalArgumentException("Promo code id cannot contain whitespace");
        }
        if (!node.isMap() && node.raw() != null) {
            throw new IllegalArgumentException("Promo code '" + canonicalId + "' must be a mapping");
        }
        Reward reward = readReward(node.node("reward"), canonicalId);
        String event = readEvent(node.node("event"), canonicalId);
        int maxUses = readNonNegative(node.node("max-uses"), "max-uses", canonicalId, 0);
        int maxUsesPerAccount = readPositive(node.node("max-uses-per-account"),
                "max-uses-per-account", canonicalId, 1);
        Instant availableFrom = readInstant(node.node("available-from"), "available-from", canonicalId);
        Instant availableUntil = readInstant(node.node("available-until"), "available-until", canonicalId);
        if (availableFrom != null && availableUntil != null && !availableFrom.isBefore(availableUntil)) {
            throw new IllegalArgumentException("Promo code '" + canonicalId
                    + "' has an empty availability window");
        }
        RewardFields rewardFields = readRewardFields(node.node("reward"));
        return new PromoCode(canonicalId, configuredId, reward, event, maxUses, maxUsesPerAccount,
                availableFrom, availableUntil, rewardFields.type(), rewardFields.value(),
                rewardFields.durationSeconds());
    }

    /**
     * Normalizes a promotional code to the lowercase form used for lookups.
     *
     * @param id raw code typed by a player or used as a configuration key
     * @return trimmed code in {@link Locale#ROOT} lowercase
     * @throws NullPointerException if {@code id} is {@code null}
     */
    static String canonicalId(String id) {
        return Objects.requireNonNull(id, "Promo code id cannot be null")
                .strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the canonical code identifier.
     *
     * @return normalized code used in configuration and redemption storage
     */
    String id() {
        return id;
    }

    /**
     * Returns the code identifier as configured, after stripping surrounding whitespace.
     * <p>
     * Case and internal spelling are preserved. The value is intended for published events;
     * lookups and redemption storage continue to use the canonical {@link #id()}.
     *
     * @return configured code identifier with surrounding whitespace removed
     */
    String configuredId() {
        return configuredId;
    }

    /**
     * Returns the optional reward delivered by this code.
     *
     * @return reward definition, or {@code null} for an event-only code
     */
    Reward reward() {
        return reward;
    }

    /**
     * Returns the event name published after a successful redemption.
     *
     * @return configured event name, or {@link #DEFAULT_EVENT} when none is configured
     */
    String event() {
        return event;
    }

    /**
     * Returns the maximum number of redemptions across all accounts.
     *
     * @return maximum uses, or {@code 0} when the code has no global limit
     */
    int maxUses() {
        return maxUses;
    }

    /**
     * Returns the maximum number of redemptions per account.
     *
     * @return positive maximum uses per account
     */
    int maxUsesPerAccount() {
        return maxUsesPerAccount;
    }

    /**
     * Returns the inclusive start of the availability window.
     *
     * @return first instant when the code may be redeemed, or {@code null} when unbounded
     */
    Instant availableFrom() {
        return availableFrom;
    }

    /**
     * Returns the exclusive end of the availability window.
     *
     * @return instant when the code stops being redeemable, or {@code null} when unbounded
     */
    Instant availableUntil() {
        return availableUntil;
    }

    /**
     * Checks whether the code has no reward and relies on its event listeners.
     *
     * @return {@code true} when the code only publishes an event
     */
    boolean eventOnly() {
        return reward == null;
    }

    /**
     * Returns the configured reward type.
     *
     * @return {@code kit}, {@code permission}, or {@code null} for an event-only code
     */
    String rewardType() {
        return rewardType;
    }

    /**
     * Returns the configured kit identifier or permission node.
     *
     * @return reward value, or {@code null} for an event-only code
     */
    String rewardValue() {
        return rewardValue;
    }

    /**
     * Returns the requested permission grant duration.
     *
     * @return permission duration in seconds, or {@code 0} for a permanent or kit reward
     */
    int rewardDurationSeconds() {
        return rewardDurationSeconds;
    }

    /**
     * Checks whether the code may be redeemed at the given moment.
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

    private static Reward readReward(CommentedConfigurationNode node, String codeId) {
        if (node.virtual()) {
            return null;
        }
        try {
            return Reward.parse(node);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' has an invalid reward: "
                    + ex.getMessage(), ex);
        }
    }

    /**
     * Reads the already validated reward fields for administrative descriptions.
     *
     * @param node reward configuration node
     * @return configured type, value and permission duration
     */
    private static RewardFields readRewardFields(CommentedConfigurationNode node) {
        if (node.virtual()) {
            return new RewardFields(null, null, 0);
        }
        String kit = optionalText(node.node("kit"));
        if (!kit.isEmpty()) {
            return new RewardFields("kit", kit, 0);
        }
        String permission = optionalText(node.node("permission"));
        if (permission.isEmpty()) {
            return new RewardFields(null, null, 0);
        }
        Object rawDuration = node.node("duration-seconds").raw();
        int duration = rawDuration instanceof Number number ? number.intValue() : 0;
        return new RewardFields("permission", permission, duration);
    }

    private static String optionalText(CommentedConfigurationNode node) {
        Object raw = node.raw();
        return raw instanceof String text ? text.strip() : "";
    }

    private static String readEvent(CommentedConfigurationNode node, String codeId) {
        Object raw = node.raw();
        if (raw == null) {
            return DEFAULT_EVENT;
        }
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' event must be a string");
        }
        String value = text.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' event cannot be blank");
        }
        if (containsWhitespace(value)) {
            throw new IllegalArgumentException("Promo code '" + codeId
                    + "' event cannot contain whitespace");
        }
        validateEventName(value);
        return value;
    }

    /**
     * Rejects event names that promotional codes must not publish.
     * <p>
     * The fixed reward events are published with arguments that are incompatible with the
     * promo redemption payload, so a code must never reuse their names. Every other name,
     * including {@link RewardEvents#PROMO_REDEEMED}, remains available.
     *
     * @param name event name configured for a promotional code
     * @throws IllegalArgumentException if the name is one of the reserved reward events
     */
    static void validateEventName(String name) {
        if (RESERVED_EVENTS.contains(name)) {
            throw new IllegalArgumentException(
                    "Event '" + name + "' is reserved for reward delivery");
        }
    }

    private static int readNonNegative(CommentedConfigurationNode node, String field, String codeId,
                                       int fallback) {
        Object raw = node.raw();
        if (raw == null) {
            return fallback;
        }
        long value = integral(raw, field, codeId);
        if (value < 0 || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' " + field
                    + " must be non-negative");
        }
        return (int) value;
    }

    private static int readPositive(CommentedConfigurationNode node, String field, String codeId,
                                    int fallback) {
        Object raw = node.raw();
        if (raw == null) {
            return fallback;
        }
        long value = integral(raw, field, codeId);
        if (value < 1 || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' " + field
                    + " must be a positive integer");
        }
        return (int) value;
    }

    private static Instant readInstant(CommentedConfigurationNode node, String field, String codeId) {
        Object raw = node.raw();
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' " + field
                    + " must be an ISO-8601 timestamp");
        }
        String value = text.strip();
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ex) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignored) {
                throw new IllegalArgumentException("Promo code '" + codeId + "' " + field
                        + " is not an ISO-8601 timestamp: " + value, ex);
            }
        }
    }

    private static long integral(Object raw, String description, String codeId) {
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' " + description
                    + " must be an integer");
        }
        double value = number.doubleValue();
        long integral = number.longValue();
        if (Double.isNaN(value) || Double.isInfinite(value) || value != (double) integral) {
            throw new IllegalArgumentException("Promo code '" + codeId + "' " + description
                    + " must be an integer");
        }
        return integral;
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Validated reward fields retained for administrative display.
     *
     * @param type            reward type, or {@code null} for an event-only code
     * @param value           kit identifier or permission node, or {@code null} for an event-only code
     * @param durationSeconds permission grant duration in seconds
     */
    private record RewardFields(String type, String value, int durationSeconds) {
    }
}
