package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WanderersSurvivalTest {

    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000801");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-000000000802");
    private static final UUID THIRD = UUID.fromString("00000000-0000-0000-0000-000000000803");

    @Test
    void survivalFlagDefaultsOnAndCanBeDisabled() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        assertTrue(new Wanderers(root).survivalEnabled());

        root.node("population").node("enabled").raw(true);
        assertTrue(new Wanderers(root).survivalEnabled());

        root.node("population").node("survival").node("enabled").raw(false);
        assertFalse(new Wanderers(root).survivalEnabled());

        root.node("population").node("survival").node("enabled").raw("false");
        assertTrue(new Wanderers(root).survivalEnabled());
    }

    @Test
    void membersAndCompanionsTrackCurrentGroupWithoutCopyingSnapshots() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("population").node("enabled").raw(true);
        root.node("population").node("survival").node("enabled").raw(true);
        Wanderers wanderers = new Wanderers(root);
        Citizen first = citizen(FIRST, "Wanderer1");
        Citizen second = citizen(SECOND, "Wanderer2");
        Citizen third = citizen(THIRD, "Wanderer3");

        wanderers.accepted(List.of(first, second), 1_000L);
        wanderers.accepted(List.of(third), 2_000L);

        assertTrue(wanderers.companions(FIRST, SECOND));
        assertTrue(wanderers.companions(SECOND, FIRST));
        assertFalse(wanderers.companions(FIRST, THIRD));
        assertFalse(wanderers.companions(FIRST, null));
        assertFalse(wanderers.companions(null, FIRST));
        assertTrue(wanderers.companions(FIRST, FIRST));

        assertEquals(List.of(FIRST, SECOND), wanderers.members(FIRST));
        assertSame(wanderers.members(FIRST), wanderers.members(SECOND));
        assertTrue(wanderers.members(UUID.randomUUID()).isEmpty());
        assertTrue(wanderers.members(null).isEmpty());

        wanderers.danger(FIRST, 4, 5, 3_000L);
        wanderers.danger(null, 4, 5, 3_000L);
        wanderers.forget(SECOND);
        assertEquals(List.of(FIRST), wanderers.members(FIRST));
        assertFalse(wanderers.companions(FIRST, SECOND));
        assertTrue(wanderers.members(SECOND).isEmpty());
        assertEquals(List.of(THIRD), wanderers.members(THIRD));
    }

    @Test
    void disabledSurvivalRejectsGoalsButKeepsLegacyTargetAvailable() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("population").node("enabled").raw(true);
        root.node("population").node("survival").node("enabled").raw(false);
        Wanderers wanderers = new Wanderers(root, new FakeGoalWorld());
        Citizen first = citizen(FIRST, "Wanderer1");
        CitizenIndex index = new CitizenIndex();
        index.put(first);
        wanderers.accepted(List.of(first), 0L);

        assertFalse(wanderers.survivalEnabled());
        assertNull(wanderers.goal(first, 1_000L, null, index, activity -> true));
        assertNull(wanderers.goal(null, 1_000L, null, index, activity -> true));
        assertNull(wanderers.goal(first, 1_000L, null, null, activity -> true));

        CommentedConfigurationNode enabledRoot = CommentedConfigurationNode.root();
        enabledRoot.node("population").node("enabled").raw(true);
        Wanderers enabled = new Wanderers(enabledRoot, new FakeGoalWorld());
        assertNull(enabled.goal(first, 1_000L, null, index, activity -> true));
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 1.5f, 2.5f, 0, 0f, Gait.WALK);
    }
}
