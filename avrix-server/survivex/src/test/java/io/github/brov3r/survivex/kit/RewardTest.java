package io.github.brov3r.survivex.kit;

import com.avrix.api.permissions.PlayerPermission;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests reward configuration parsing and permission-expiry safety without a game runtime.
 */
class RewardTest {

    private static final String VIP = "survivex.kit.vip";

    @Test
    void parsesStarterKitReward() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("kit").raw("Starter");

        Reward reward = Reward.parse(node);

        assertEquals("starter", reward.kitId());
        assertNull(reward.permission());
        assertEquals(0, reward.durationSeconds());
    }

    @Test
    void parsesPermissionRewardWithDuration() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("permission").raw("SurviveX.Kit.VIP");
        node.node("duration-seconds").raw(3600);

        Reward reward = Reward.parse(node);

        assertNull(reward.kitId());
        assertEquals(VIP, reward.permission());
        assertEquals(3600, reward.durationSeconds());
    }

    @Test
    void missingDurationMeansPermanent() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("permission").raw(VIP);

        assertEquals(0, Reward.parse(node).durationSeconds());
    }

    @Test
    void rejectsBothOrNeitherRewardTarget() {
        CommentedConfigurationNode both = CommentedConfigurationNode.root();
        both.node("kit").raw("starter");
        both.node("permission").raw(VIP);
        assertThrows(IllegalArgumentException.class, () -> Reward.parse(both));

        CommentedConfigurationNode neither = CommentedConfigurationNode.root();
        assertThrows(IllegalArgumentException.class, () -> Reward.parse(neither));
    }

    @Test
    void ignoresWhitespaceOnlyTargetButRejectsInternalWhitespace() {
        CommentedConfigurationNode blankKit = CommentedConfigurationNode.root();
        blankKit.node("kit").raw("   ");
        blankKit.node("permission").raw(VIP);
        assertEquals(VIP, Reward.parse(blankKit).permission());

        CommentedConfigurationNode spacedKit = CommentedConfigurationNode.root();
        spacedKit.node("kit").raw("sta rter");
        assertThrows(IllegalArgumentException.class, () -> Reward.parse(spacedKit));

        CommentedConfigurationNode spacedPermission = CommentedConfigurationNode.root();
        spacedPermission.node("permission").raw("survivex kit vip");
        assertThrows(IllegalArgumentException.class, () -> Reward.parse(spacedPermission));
    }

    @Test
    void rejectsMalformedDurationInsteadOfBecomingPermanent() {
        List<Object> invalidDurations = List.of(-1, 1.5, "60", true, 2_147_483_648L);

        for (Object invalid : invalidDurations) {
            CommentedConfigurationNode node = CommentedConfigurationNode.root();
            node.node("kit").raw("starter");
            node.node("duration-seconds").raw(invalid);
            assertThrows(IllegalArgumentException.class, () -> Reward.parse(node));
        }
    }

    @Test
    void rejectsNonStringRewardTargets() {
        CommentedConfigurationNode numericKit = CommentedConfigurationNode.root();
        numericKit.node("kit").raw(5);
        assertThrows(IllegalArgumentException.class, () -> Reward.parse(numericKit));

        CommentedConfigurationNode booleanPermission = CommentedConfigurationNode.root();
        booleanPermission.node("permission").raw(false);
        assertThrows(IllegalArgumentException.class, () -> Reward.parse(booleanPermission));
    }

    @Test
    void permanentOrLongerGrantIsNeverShortened() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(Reward.hasLongerGrant(
                List.of(PlayerPermission.permanent(VIP)), VIP, now.plusSeconds(60)));
        assertTrue(Reward.hasLongerGrant(
                List.of(PlayerPermission.temporary(VIP, now.plusSeconds(120))),
                VIP, now.plusSeconds(60)));
    }

    @Test
    void shorterOrEqualGrantCanBeExtended() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        assertFalse(Reward.hasLongerGrant(
                List.of(PlayerPermission.temporary(VIP, now.plusSeconds(30))),
                VIP, now.plusSeconds(60)));
        assertFalse(Reward.hasLongerGrant(
                List.of(PlayerPermission.temporary(VIP, now.plusSeconds(60))),
                VIP, now.plusSeconds(60)));
        assertFalse(Reward.hasLongerGrant(
                List.of(PlayerPermission.temporary(VIP, now.plusSeconds(120))), VIP, null));
    }

    @Test
    void canonicalKitKeyWinsOverMixedCaseDuplicate() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("kits", "Starter", "items", "Base.Apple").raw(9);
        root.node("kits", "starter", "items", "Base.Bandage").raw(1);
        CommandBook book = new CommandBook(new Object(), root);

        Kit kit = KitCommands.loadKits(book).get("starter");

        assertNotNull(kit);
        assertTrue(kit.items().containsKey("Base.Bandage"));
        assertFalse(kit.items().containsKey("Base.Apple"));
        assertFalse(KitCommands.lookupRewardKit(book, "starter").items().containsKey("Base.Apple"));
    }

    @Test
    void invalidCanonicalKeyBlocksMixedCaseDuplicate() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("kits", "Starter", "items", "Base.Apple").raw(9);
        root.node("kits", "starter", "items", "Base.Bandage").raw(0);
        CommandBook book = new CommandBook(new Object(), root);

        assertNull(KitCommands.loadKits(book).get("starter"));
        assertNull(KitCommands.lookupRewardKit(book, "starter"));
    }

    @Test
    void rejectsNegatedPermissionReward() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("permission").raw("-" + VIP);

        assertThrows(IllegalArgumentException.class, () -> Reward.parse(node));
    }

    @Test
    void otherNodesAndNegatedEntriesDoNotBlockGrant() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        assertFalse(Reward.hasLongerGrant(
                List.of(PlayerPermission.permanent("other.permission")), VIP, now.plusSeconds(60)));
        assertFalse(Reward.hasLongerGrant(
                List.of(PlayerPermission.permanent("-" + VIP)), VIP, now.plusSeconds(60)));
    }
}
