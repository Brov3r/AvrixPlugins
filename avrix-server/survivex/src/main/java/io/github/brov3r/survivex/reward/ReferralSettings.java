package io.github.brov3r.survivex.reward;

import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.Reward;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.Objects;

/**
 * Validated referral settings parsed from the {@code referrals} configuration section.
 * <p>
 * Missing defaults are written into the raw tree without touching user values, and a reward that
 * exists but carries no kit is kept as configured so permission-only rewards survive reloads.
 * Invalid values fall back to safe defaults or disable the affected reward instead of widening
 * what a player may receive.
 */
final class ReferralSettings {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReferralSettings.class);
    private static final String SECTION = "referrals";
    private static final String BIND_MINUTES = "bind-minutes";
    private static final String REWARD_MINUTES = "reward-minutes";
    private static final String INVITER_REWARD = "inviter-reward";
    private static final String INVITEE_REWARD = "invitee-reward";
    private static final String DEFAULT_KIT = "starter";
    private static final int DEFAULT_BIND_MINUTES = 30;
    private static final int DEFAULT_REWARD_MINUTES = 60;
    private static final long MAX_MINUTES = 525_600L;

    private final long bindSeconds;
    private final long rewardSeconds;
    private final Reward inviterReward;
    private final Reward inviteeReward;

    private ReferralSettings(long bindSeconds, long rewardSeconds,
                             Reward inviterReward, Reward inviteeReward) {
        this.bindSeconds = bindSeconds;
        this.rewardSeconds = rewardSeconds;
        this.inviterReward = inviterReward;
        this.inviteeReward = inviteeReward;
    }

    /**
     * Loads referral settings from the plugin configuration and writes missing defaults.
     *
     * @param book command book that owns the raw configuration root
     * @return validated settings; the caller persists the mutated tree
     * @throws NullPointerException if {@code book} is {@code null}
     */
    static ReferralSettings load(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        return from(book.root());
    }

    /**
     * Ensures defaults, then validates the referral section of the supplied root node.
     *
     * @param root raw root node of the plugin configuration
     * @return validated settings
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static ReferralSettings from(CommentedConfigurationNode root) {
        ensureDefaults(root);
        CommentedConfigurationNode section = root.node(SECTION);
        if (!section.isMap()) {
            return new ReferralSettings(DEFAULT_BIND_MINUTES * 60L, DEFAULT_REWARD_MINUTES * 60L,
                    null, null);
        }
        long bindMinutes = readMinutes(section.node(BIND_MINUTES), BIND_MINUTES, DEFAULT_BIND_MINUTES);
        long rewardMinutes = readMinutes(section.node(REWARD_MINUTES), REWARD_MINUTES,
                DEFAULT_REWARD_MINUTES);
        return new ReferralSettings(bindMinutes * 60L, rewardMinutes * 60L,
                parseReward(section.node(INVITER_REWARD), INVITER_REWARD),
                parseReward(section.node(INVITEE_REWARD), INVITEE_REWARD));
    }

    /**
     * Writes only the referral settings that are absent from the configuration.
     * <p>
     * Existing scalars are preserved, and an existing reward mapping is never extended with a
     * default kit, because a reward that only lists a permission must stay permission-only.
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
            LOGGER.warn("Referral section '{}' must be a mapping; configured rewards are ignored",
                    SECTION);
            return;
        }
        fill(section.node(BIND_MINUTES), DEFAULT_BIND_MINUTES);
        fill(section.node(REWARD_MINUTES), DEFAULT_REWARD_MINUTES);
        fillReward(section.node(INVITER_REWARD));
        fillReward(section.node(INVITEE_REWARD));
    }

    /**
     * Returns the playtime window during which a player may link an inviter.
     *
     * @return window length in seconds
     */
    long bindSeconds() {
        return bindSeconds;
    }

    /**
     * Returns the invited player's total playtime required before either side may claim.
     *
     * @return required playtime in seconds
     */
    long rewardSeconds() {
        return rewardSeconds;
    }

    /**
     * Returns the configured reward of one invitation side.
     *
     * @param role invitation side whose reward is requested
     * @return reward definition, or {@code null} when that side has no valid reward
     * @throws NullPointerException if {@code role} is {@code null}
     */
    Reward reward(ReferralStore.ClaimRole role) {
        Objects.requireNonNull(role, "Claim role cannot be null");
        return role == ReferralStore.ClaimRole.INVITER ? inviterReward : inviteeReward;
    }

    private static void writeDefaults(CommentedConfigurationNode section) {
        section.comment("Referral rewards. /ref shows the personal code, /ref <code> links an inviter\n"
                + "within the first bind-minutes of playtime, and /ref claim grants one available\n"
                + "reward per call after the invited player has reward-minutes of total playtime.\n"
                + "A reward with only a permission and no kit is allowed.");
        section.node(BIND_MINUTES).raw(DEFAULT_BIND_MINUTES);
        section.node(BIND_MINUTES).comment("Minutes of playtime during which an inviter can be linked.");
        section.node(REWARD_MINUTES).raw(DEFAULT_REWARD_MINUTES);
        section.node(REWARD_MINUTES).comment("Total playtime of the invited player before rewards unlock.");
        CommentedConfigurationNode inviter = section.node(INVITER_REWARD);
        inviter.node("kit").raw(DEFAULT_KIT);
        inviter.comment("Reward for the player whose code was used.");
        CommentedConfigurationNode invitee = section.node(INVITEE_REWARD);
        invitee.node("kit").raw(DEFAULT_KIT);
        invitee.comment("Reward for the invited player.");
    }

    private static void fill(CommentedConfigurationNode node, int value) {
        if (node.virtual() || node.raw() == null) {
            node.raw(value);
        }
    }

    private static void fillReward(CommentedConfigurationNode node) {
        if (node.virtual() || node.raw() == null) {
            node.node("kit").raw(DEFAULT_KIT);
        }
    }

    private static long readMinutes(CommentedConfigurationNode node, String field, long fallback) {
        Object raw = node.raw();
        if (raw == null) {
            return fallback;
        }
        if (!(raw instanceof Number number)) {
            LOGGER.warn("Referral '{}' must be a whole number of minutes; using {}", field, fallback);
            return fallback;
        }
        double numeric = number.doubleValue();
        long value = number.longValue();
        if (!Double.isFinite(numeric) || numeric != (double) value || value < 1L || value > MAX_MINUTES) {
            LOGGER.warn("Referral '{}' must be between 1 and {} minutes; using {}",
                    field, MAX_MINUTES, fallback);
            return fallback;
        }
        return value;
    }

    private static Reward parseReward(CommentedConfigurationNode node, String label) {
        if (node.virtual() || node.raw() == null) {
            return null;
        }
        try {
            return Reward.parse(node);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Ignoring invalid referral reward '{}': {}", label, ex.getMessage());
            return null;
        }
    }
}
