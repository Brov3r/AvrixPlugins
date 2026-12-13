package io.github.brov3r.survivex.kit;

import com.avrix.api.events.EventManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

/**
 * Publishes the fixed {@code SurviveX_} reward events that report successfully received rewards.
 * <p>
 * Each event marks a completed delivery, not an attempted claim. A permission reward reported here
 * does not shorten an existing longer grant and is still counted as received. The referral bound
 * event marks a completed code binding, not a reward receipt. Reward payloads carry {@code type}
 * ({@code kit} or {@code permission}), {@code value} (canonical kit id or permission node) and
 * {@code durationSeconds} ({@code 0} for a kit or a permanent permission). Promo rewards are
 * handled separately and are not published by this class.
 */
public final class RewardEvents {

    private static final Logger LOGGER = LoggerFactory.getLogger(RewardEvents.class);

    /**
     * Event name for a successfully claimed kit.
     * <p>
     * Payload signature: {@code (IsoPlayer player, String kitId, int count)}.
     */
    public static final String KIT_CLAIMED = "SurviveX_KitClaimed";

    /**
     * Event name for a successfully received daily reward.
     * <p>
     * Payload signature: {@code (IsoPlayer player, int day, String type, String value,
     * int durationSeconds)}.
     */
    public static final String DAILY_CLAIMED = "SurviveX_DailyClaimed";

    /**
     * Event name for a successfully bound referral.
     * <p>
     * Payload signature: {@code (IsoPlayer player, String inviter, String invitee, String code)}.
     */
    public static final String REFERRAL_BOUND = "SurviveX_ReferralBound";

    /**
     * Event name for a referral reward successfully received by the inviter.
     * <p>
     * Payload signature: {@code (IsoPlayer player, String inviter, String invitee, String type,
     * String value, int durationSeconds)}.
     */
    public static final String REFERRAL_INVITER_CLAIMED = "SurviveX_ReferralInviterClaimed";

    /**
     * Event name for a referral reward successfully received by the invitee.
     * <p>
     * Payload signature: {@code (IsoPlayer player, String inviter, String invitee, String type,
     * String value, int durationSeconds)}.
     */
    public static final String REFERRAL_INVITEE_CLAIMED = "SurviveX_ReferralInviteeClaimed";

    /**
     * Event name for a successfully redeemed promo code.
     * <p>
     * Payload signature: {@code (IsoPlayer player, String code)}. Publication is handled by
     * {@code PromoCommands}, not by this class.
     */
    public static final String PROMO_REDEEMED = "SurviveX_PromoRedeemed";

    private static final String REWARD_TYPE_KIT = "kit";
    private static final String REWARD_TYPE_PERMISSION = "permission";

    /**
     * Prevents instantiation of the static reward event publisher.
     *
     * @throws UnsupportedOperationException always
     */
    private RewardEvents() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Publishes the {@code SurviveX_KitClaimed} event for a claimed kit.
     *
     * @param player player who claimed the kit
     * @param kitId  claimed kit identifier
     * @param count  total number of items delivered
     */
    static void kitClaimed(IsoPlayer player, String kitId, int count) {
        publish(KIT_CLAIMED, player, kitId, count);
    }

    /**
     * Publishes the {@code SurviveX_DailyClaimed} event for a received daily reward.
     *
     * @param player player who received the daily reward
     * @param day    claimed streak day
     * @param reward delivered daily reward
     * @throws NullPointerException if {@code reward} is {@code null}
     */
    public static void dailyClaimed(IsoPlayer player, int day, Reward reward) {
        publish(DAILY_CLAIMED, player, day,
                rewardType(reward), rewardValue(reward), rewardDuration(reward));
    }

    /**
     * Publishes the {@code SurviveX_ReferralBound} event for a newly bound referral.
     *
     * @param player  player who entered the referral code
     * @param inviter inviter account name
     * @param invitee invitee account name
     * @param code    referral code that was bound
     */
    public static void referralBound(IsoPlayer player, String inviter, String invitee, String code) {
        publish(REFERRAL_BOUND, player, inviter, invitee, code);
    }

    /**
     * Publishes the inviter or invitee claim event for a received referral reward.
     *
     * @param player       player who received the referral reward
     * @param inviter      inviter account name
     * @param invitee      invitee account name
     * @param inviterClaim whether the inviter received the reward instead of the invitee
     * @param reward       delivered referral reward
     * @throws NullPointerException if {@code reward} is {@code null}
     */
    public static void referralClaimed(IsoPlayer player, String inviter, String invitee,
                                       boolean inviterClaim, Reward reward) {
        String event = inviterClaim ? REFERRAL_INVITER_CLAIMED : REFERRAL_INVITEE_CLAIMED;
        publish(event, player, inviter, invitee,
                rewardType(reward), rewardValue(reward), rewardDuration(reward));
    }

    private static void publish(String event, Object... args) {
        try {
            EventManager.publish(event, args);
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to publish reward event '{}'", event, ex);
        }
    }

    private static String rewardType(Reward reward) {
        return reward.kitId() == null ? REWARD_TYPE_PERMISSION : REWARD_TYPE_KIT;
    }

    private static String rewardValue(Reward reward) {
        String kitId = reward.kitId();
        return kitId == null ? reward.permission() : kitId;
    }

    private static int rewardDuration(Reward reward) {
        return reward.kitId() == null ? reward.durationSeconds() : 0;
    }
}
