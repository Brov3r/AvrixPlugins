package io.github.brov3r.survivex.reward;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferralSettingsTest {

    @Test
    void defaultsAreAddedWithoutOverwritingExistingValues() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("referrals", "bind-minutes").raw(5);

        ReferralSettings settings = ReferralSettings.from(root);

        assertEquals(300L, settings.bindSeconds());
        assertEquals(3600L, settings.rewardSeconds());
        assertEquals(5, root.node("referrals", "bind-minutes").getInt());
        assertEquals("starter", root.node("referrals", "invitee-reward", "kit").getString());
        assertNotNull(settings.reward(ReferralStore.ClaimRole.INVITER));
        assertNotNull(settings.reward(ReferralStore.ClaimRole.INVITEE));
    }

    @Test
    void permissionOnlyRewardIsNotExtendedWithDefaultKit() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("referrals", "inviter-reward", "permission").raw("survivex.referral.vip");

        ReferralSettings.ensureDefaults(root);

        assertEquals("survivex.referral.vip",
                root.node("referrals", "inviter-reward", "permission").getString());
        assertTrue(root.node("referrals", "inviter-reward", "kit").virtual());
    }

    @Test
    void invalidMinutesFallBackToDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("referrals", "bind-minutes").raw(0);
        root.node("referrals", "reward-minutes").raw("often");

        ReferralSettings settings = ReferralSettings.from(root);

        assertEquals(1800L, settings.bindSeconds());
        assertEquals(3600L, settings.rewardSeconds());
    }

    @Test
    void malformedRewardDisablesOnlyThatSide() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("referrals", "inviter-reward").raw("starter");

        ReferralSettings settings = ReferralSettings.from(root);

        assertNull(settings.reward(ReferralStore.ClaimRole.INVITER));
        assertNotNull(settings.reward(ReferralStore.ClaimRole.INVITEE));
    }
}
