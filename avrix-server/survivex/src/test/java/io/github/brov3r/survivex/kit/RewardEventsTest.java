package io.github.brov3r.survivex.kit;

import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests reward event payloads and routing through the real Avrix event bus.
 */
class RewardEventsTest {

    private final List<Captured> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        events.clear();
        EventManager.register(this, this);
    }

    @AfterEach
    void tearDown() {
        EventManager.unregisterAll(this);
    }

    @Test
    void kitClaimedPublishesExactPayload() {
        RewardEvents.kitClaimed(null, "starter", 3);

        assertEquals(List.of(captured("SurviveX_KitClaimed", null, "starter", 3)), events);
    }

    @Test
    void dailyKitRewardPublishesOnlyTheDailyEvent() {
        Reward reward = Reward.parse(rewardNode("kit", "Starter"));

        RewardEvents.dailyClaimed(null, 4, reward);

        assertEquals(List.of(captured("SurviveX_DailyClaimed", null, 4, "kit", "starter", 0)), events);
    }

    @Test
    void dailyPermissionRewardPublishesCanonicalPermissionAndDuration() {
        CommentedConfigurationNode node = rewardNode("permission", "SurviveX.Kit.VIP");
        node.node("duration-seconds").raw(3600);
        Reward reward = Reward.parse(node);

        RewardEvents.dailyClaimed(null, 7, reward);

        assertEquals(List.of(
                captured("SurviveX_DailyClaimed", null, 7, "permission", "survivex.kit.vip", 3600)), events);
    }

    @Test
    void referralBoundPublishesParticipantsInOrder() {
        RewardEvents.referralBound(null, "Inviter", "Invitee", "CODE1234");

        assertEquals(List.of(captured("SurviveX_ReferralBound", null, "Inviter", "Invitee", "CODE1234")),
                events);
    }

    @Test
    void referralClaimRoutesToTheClaimingSideOnly() {
        Reward permission = Reward.parse(rewardNode("permission", "SurviveX.Kit.VIP"));
        Reward kit = Reward.parse(rewardNode("kit", "Starter"));

        RewardEvents.referralClaimed(null, "Inviter", "Invitee", true, permission);
        RewardEvents.referralClaimed(null, "Inviter", "Invitee", false, kit);

        assertEquals(List.of(
                captured("SurviveX_ReferralInviterClaimed", null, "Inviter", "Invitee",
                        "permission", "survivex.kit.vip", 0),
                captured("SurviveX_ReferralInviteeClaimed", null, "Inviter", "Invitee",
                        "kit", "starter", 0)), events);
    }

    @SubscribeEvent("SurviveX_KitClaimed")
    private void onKitClaimed(IsoPlayer player, String kitId, int count) {
        events.add(captured("SurviveX_KitClaimed", player, kitId, count));
    }

    @SubscribeEvent("SurviveX_DailyClaimed")
    private void onDailyClaimed(IsoPlayer player, int day, String type, String value, int durationSeconds) {
        events.add(captured("SurviveX_DailyClaimed", player, day, type, value, durationSeconds));
    }

    @SubscribeEvent("SurviveX_ReferralBound")
    private void onReferralBound(IsoPlayer player, String inviter, String invitee, String code) {
        events.add(captured("SurviveX_ReferralBound", player, inviter, invitee, code));
    }

    @SubscribeEvent("SurviveX_ReferralInviterClaimed")
    private void onReferralInviterClaimed(IsoPlayer player, String inviter, String invitee,
                                          String type, String value, int durationSeconds) {
        events.add(captured("SurviveX_ReferralInviterClaimed", player, inviter, invitee,
                type, value, durationSeconds));
    }

    @SubscribeEvent("SurviveX_ReferralInviteeClaimed")
    private void onReferralInviteeClaimed(IsoPlayer player, String inviter, String invitee,
                                          String type, String value, int durationSeconds) {
        events.add(captured("SurviveX_ReferralInviteeClaimed", player, inviter, invitee,
                type, value, durationSeconds));
    }

    private static CommentedConfigurationNode rewardNode(String field, String value) {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node(field).raw(value);
        return node;
    }

    private static Captured captured(String name, Object... values) {
        return new Captured(name, Arrays.asList(values));
    }

    private record Captured(String name, List<Object> values) {
    }
}
