package io.github.brov3r.survivex.reward;

import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.Reward;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Validated daily reward settings parsed from the {@code daily} configuration section.
 * <p>
 * Missing defaults are written into the raw tree without touching user values. The reward mapping
 * is keyed by consecutive claim day; a day without an entry uses the day one reward, and the highest
 * configured day ends the cycle before it restarts. Invalid time zones fall back to UTC and invalid
 * reward entries are skipped instead of widening what a player may receive.
 */
final class DailySettings {

    private static final Logger LOGGER = LoggerFactory.getLogger(DailySettings.class);
    private static final String SECTION = "daily";
    private static final String TIMEZONE = "timezone";
    private static final String REWARDS = "rewards";
    private static final String DEFAULT_TIMEZONE = "UTC";
    private static final String DEFAULT_KIT = "starter";
    private static final String DEFAULT_VIP_KIT = "vip";
    private static final int DEFAULT_CYCLE_DAY = 7;
    private static final int FALLBACK_DAY = 1;

    private final ZoneId zone;
    private final NavigableMap<Integer, Reward> rewards;

    private DailySettings(ZoneId zone, NavigableMap<Integer, Reward> rewards) {
        this.zone = zone;
        this.rewards = rewards;
    }

    /**
     * Loads daily settings from the plugin configuration and writes missing defaults.
     *
     * @param book command book that owns the raw configuration root
     * @return validated settings; the caller persists the mutated tree
     * @throws NullPointerException if {@code book} is {@code null}
     */
    static DailySettings load(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        return from(book.root());
    }

    /**
     * Ensures defaults, then validates the daily section of the supplied root node.
     *
     * @param root raw root node of the plugin configuration
     * @return validated settings
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static DailySettings from(CommentedConfigurationNode root) {
        Objects.requireNonNull(root, "Configuration root cannot be null");
        ensureDefaults(root);
        CommentedConfigurationNode section = root.node(SECTION);
        if (!section.isMap()) {
            return new DailySettings(ZoneId.of(DEFAULT_TIMEZONE), new TreeMap<>());
        }
        return new DailySettings(readZone(section.node(TIMEZONE)),
                readRewards(section.node(REWARDS)));
    }

    /**
     * Writes only the daily settings that are absent from the configuration.
     * <p>
     * Existing scalars and reward mappings are preserved. The default mapping grants day one and
     * day seven and therefore defines a seven-day cycle.
     *
     * @param root raw root node of the plugin configuration
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static void ensureDefaults(CommentedConfigurationNode root) {
        Objects.requireNonNull(root, "Configuration root cannot be null");
        CommentedConfigurationNode section = root.node(SECTION);
        if (section.virtual() || section.raw() == null) {
            writeDefaults(section);
            return;
        }
        if (!section.isMap()) {
            LOGGER.warn("Daily section '{}' must be a mapping; configured rewards are ignored", SECTION);
            return;
        }
        CommentedConfigurationNode timezone = section.node(TIMEZONE);
        if (timezone.virtual() || timezone.raw() == null) {
            timezone.raw(DEFAULT_TIMEZONE);
        }
        CommentedConfigurationNode rewards = section.node(REWARDS);
        if (rewards.virtual() || rewards.raw() == null) {
            writeDefaultRewards(rewards);
        }
    }

    /**
     * Returns the time zone used to resolve the local claim date.
     *
     * @return configured zone, or UTC when the configured value is missing or invalid
     */
    ZoneId zone() {
        return zone;
    }

    /**
     * Returns the current local claim date.
     *
     * @return today in the configured time zone
     */
    LocalDate today() {
        return LocalDate.now(zone);
    }

    /**
     * Returns the reward configured for a streak day.
     * <p>
     * A missing day uses the day one reward. An empty mapping or a missing day one entry yields
     * {@code null} instead of inventing a reward.
     *
     * @param streakDay consecutive claim day, starting at {@code 1}
     * @return reward definition, or {@code null} when no reward is configured for the day
     */
    Reward rewardFor(int streakDay) {
        if (streakDay <= 0) {
            return null;
        }
        Reward reward = rewards.get(streakDay);
        return reward != null ? reward : rewards.get(FALLBACK_DAY);
    }

    /**
     * Checks whether a streak day can be claimed with this reward mapping.
     *
     * @param streakDay consecutive claim day, starting at {@code 1}
     * @return {@code true} when the day itself or the day one fallback has a reward
     */
    boolean hasReward(int streakDay) {
        if (streakDay <= 0) {
            return false;
        }
        return rewards.containsKey(streakDay) || rewards.containsKey(FALLBACK_DAY);
    }

    /**
     * Returns the number of days in one streak cycle.
     * <p>
     * The highest configured reward day ends the cycle. An empty mapping still has a cycle length
     * of one so that callers can evaluate it safely.
     *
     * @return highest configured reward day, or {@code 1} when no reward is configured
     */
    int cycleLength() {
        return rewards.isEmpty() ? 1 : rewards.lastKey();
    }

    private static void writeDefaults(CommentedConfigurationNode section) {
        section.comment("Daily login rewards. A player may claim once per local date in timezone.\n"
                + "rewards maps consecutive claim days to a kit or permission reward. A day\n"
                + "without an entry uses day 1, and the sequence restarts after the highest day.");
        section.node(TIMEZONE).raw(DEFAULT_TIMEZONE);
        writeDefaultRewards(section.node(REWARDS));
    }

    private static void writeDefaultRewards(CommentedConfigurationNode rewards) {
        rewards.comment("Rewards by consecutive claim day; the highest key ends the cycle.");
        rewards.node(Integer.toString(FALLBACK_DAY)).node("kit").raw(DEFAULT_KIT);
        rewards.node(Integer.toString(DEFAULT_CYCLE_DAY)).node("kit").raw(DEFAULT_VIP_KIT);
    }

    private static ZoneId readZone(CommentedConfigurationNode node) {
        Object raw = node.raw();
        if (raw == null) {
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        if (!(raw instanceof String text)) {
            LOGGER.warn("Daily timezone must be a string; using {}", DEFAULT_TIMEZONE);
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        String value = text.strip();
        if (value.isEmpty()) {
            LOGGER.warn("Daily timezone is blank; using {}", DEFAULT_TIMEZONE);
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        try {
            return ZoneId.of(value);
        } catch (DateTimeException ex) {
            LOGGER.warn("Invalid daily timezone '{}'; using {}", value, DEFAULT_TIMEZONE, ex);
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
    }

    private static NavigableMap<Integer, Reward> readRewards(CommentedConfigurationNode node) {
        if (node.virtual() || node.raw() == null) {
            return Collections.emptyNavigableMap();
        }
        if (!node.isMap()) {
            LOGGER.warn("Daily rewards must be a mapping of days to rewards; rewards are ignored");
            return Collections.emptyNavigableMap();
        }

        NavigableMap<Integer, Reward> rewards = new TreeMap<>();
        for (Map.Entry<Object, CommentedConfigurationNode> entry : node.childrenMap().entrySet()) {
            Integer day = parseDay(entry.getKey());
            if (day == null) {
                LOGGER.warn("Ignoring daily reward with invalid day '{}'", entry.getKey());
                continue;
            }
            try {
                rewards.put(day, Reward.parse(entry.getValue()));
            } catch (IllegalArgumentException ex) {
                LOGGER.warn("Ignoring invalid daily reward for day '{}': {}", day, ex.getMessage(), ex);
            }
        }
        if (!rewards.isEmpty() && !rewards.containsKey(FALLBACK_DAY)) {
            LOGGER.warn("Daily rewards have no day {} entry; days without a configured reward "
                    + "cannot be claimed", FALLBACK_DAY);
        }
        return Collections.unmodifiableNavigableMap(rewards);
    }

    private static Integer parseDay(Object raw) {
        String value = String.valueOf(raw).strip();
        try {
            int day = Integer.parseInt(value);
            return day > 0 ? day : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
