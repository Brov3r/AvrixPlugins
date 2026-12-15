package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WanderersTest {

    @Test
    void emptyConfigurationUsesDocumentedDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        Wanderers.Settings settings = Wanderers.loadSettings(root);

        assertFalse(settings.enabled());
        assertEquals(12, settings.maxCitizens());
        assertEquals(3, settings.groupSize());
        assertEquals(24, settings.minRadius());
        assertEquals(32, settings.maxRadius());
        assertEquals(20_000L, settings.intervalMillis());
        assertEquals(600_000L, settings.lifetimeMillis());
        assertEquals(4, settings.attempts());
        assertEquals("Wanderer", settings.namePrefix());
        assertFalse(new Wanderers(root).enabled());
    }

    @Test
    void configurationClampsBoundsAndFallsBackForMalformedValues() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommentedConfigurationNode population = root.node("population");
        population.node("enabled").raw(true);
        population.node("maxCitizens").raw(5_000);
        population.node("groupSize").raw(9);
        population.node("minRadius").raw(100);
        population.node("maxRadius").raw(50);
        population.node("intervalSeconds").raw(0);
        population.node("lifetimeSeconds").raw(999_999);
        population.node("attempts").raw(99);
        population.node("namePrefix").raw("Scout");

        Wanderers.Settings settings = Wanderers.loadSettings(root);
        assertTrue(settings.enabled());
        assertEquals(1_000, settings.maxCitizens());
        assertEquals(4, settings.groupSize());
        assertEquals(38, settings.maxRadius());
        assertEquals(38, settings.minRadius());
        assertEquals(1_000L, settings.intervalMillis());
        assertEquals(86_400_000L, settings.lifetimeMillis());
        assertEquals(32, settings.attempts());
        assertEquals("Scout", settings.namePrefix());
        assertTrue(new Wanderers(root).enabled());

        population.node("groupSize").raw(0);
        population.node("maxRadius").raw(16);
        population.node("minRadius").raw(24);
        population.node("namePrefix").raw("Bad Name");
        settings = Wanderers.loadSettings(root);
        assertEquals(1, settings.groupSize());
        assertEquals(16, settings.maxRadius());
        assertEquals(16, settings.minRadius());
        assertEquals("Wanderer", settings.namePrefix());

        population.node("maxCitizens").raw("many");
        population.node("attempts").raw(2.5);
        settings = Wanderers.loadSettings(root);
        assertEquals(12, settings.maxCitizens());
        assertEquals(4, settings.attempts());
    }

    @Test
    void buildNameKeepsValidShortNamesAndFitsLongPrefixes() {
        assertEquals("Wanderer7", Wanderers.buildName("Wanderer", 7));

        String longName = Wanderers.buildName("a".repeat(24), 12);
        assertTrue(Citizen.validName(longName));
        assertTrue(longName.endsWith("12"));
        assertEquals(24, longName.codePointCount(0, longName.length()));
    }

    @Test
    void expirationRequiresDueConditionAndWholeGroupHidden() {
        assertFalse(Wanderers.shouldExpire(1_000L, 1_000L, 10_000L, true, true));
        assertFalse(Wanderers.shouldExpire(10_999L, 1_000L, 10_000L, true, true));
        assertTrue(Wanderers.shouldExpire(11_000L, 1_000L, 10_000L, true, true));
        assertFalse(Wanderers.shouldExpire(11_000L, 1_000L, 10_000L, true, false));
        assertTrue(Wanderers.shouldExpire(5_000L, 1_000L, 10_000L, false, true));
        assertFalse(Wanderers.shouldExpire(5_000L, 1_000L, 10_000L, false, false));
    }

    @Test
    void acceptedTracksMembersAndForgetRemovesOnlyRequestedIds() {
        Wanderers wanderers = new Wanderers(CommentedConfigurationNode.root());
        Citizen first = new Citizen(UUID.randomUUID(), "Wanderer1", false,
                List.of("Base.Tshirt_WhiteTINT"), "", 1f, 2f, 0, 0f, Gait.WALK);
        Citizen second = new Citizen(UUID.randomUUID(), "Wanderer2", true,
                List.of("Base.Tshirt_WhiteTINT"), "", 2f, 2f, 0, 0f, Gait.WALK);

        wanderers.accepted(List.of(first, second), 5_000L);
        assertTrue(wanderers.contains(first.id()));
        assertTrue(wanderers.contains(second.id()));
        assertFalse(wanderers.contains(UUID.randomUUID()));
        assertFalse(wanderers.contains(null));

        wanderers.forget(first.id());
        assertFalse(wanderers.contains(first.id()));
        assertTrue(wanderers.contains(second.id()));

        wanderers.forget(second.id());
        assertFalse(wanderers.contains(second.id()));
        wanderers.accepted(null, 6_000L);
        assertFalse(wanderers.contains(second.id()));
    }

    @Test
    void configuredReadsOnlyStrictPopulationEnabledFlag() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        assertFalse(Wanderers.configured(root));

        root.node("enabled").raw(true);
        assertFalse(Wanderers.configured(root));

        root.node("population").node("enabled").raw(true);
        assertTrue(Wanderers.configured(root));

        root.node("population").node("enabled").raw("true");
        assertFalse(Wanderers.configured(root));
        root.node("population").node("enabled").raw(1);
        assertFalse(Wanderers.configured(root));
    }

    @Test
    void groupLimitUsesTrackedPopulationAndReflectsForgetting() {
        assertEquals(0, wanderers(true, 0, 3).groupLimit());

        Wanderers wanderers = wanderers(true, 4, 3);
        Citizen first = citizen(UUID.randomUUID(), "Wanderer1");
        Citizen second = citizen(UUID.randomUUID(), "Wanderer2");
        Citizen third = citizen(UUID.randomUUID(), "Wanderer3");
        Citizen fourth = citizen(UUID.randomUUID(), "Wanderer4");
        assertEquals(3, wanderers.groupLimit());

        wanderers.accepted(List.of(first, second), 1_000L);
        assertEquals(2, wanderers.groupLimit());

        wanderers.accepted(List.of(third, fourth), 2_000L);
        assertEquals(0, wanderers.groupLimit());

        wanderers.forget(second.id());
        assertEquals(1, wanderers.groupLimit());

        wanderers.forget(first.id());
        assertEquals(2, wanderers.groupLimit());
    }

    @Test
    void activeIdsPreservesGroupMemberOrderAndFiltersInactiveOrUntracked() {
        Wanderers wanderers = wanderers(true, 12, 3);
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        UUID thirdId = UUID.randomUUID();
        UUID untrackedId = UUID.randomUUID();
        Citizen first = citizen(firstId, "Wanderer1");
        Citizen second = citizen(secondId, "Wanderer2");
        Citizen third = citizen(thirdId, "Wanderer3");

        assertTrue(wanderers.activeIds(id -> true).isEmpty());
        wanderers.accepted(List.of(second, first), 1_000L);
        wanderers.accepted(List.of(third), 2_000L);
        Set<UUID> active = Set.of(firstId, thirdId, untrackedId);

        assertEquals(List.of(secondId, firstId, thirdId),
                wanderers.activeIds(id -> true));
        assertEquals(List.of(firstId, thirdId), wanderers.activeIds(active::contains));
        assertTrue(wanderers.activeIds(id -> false).isEmpty());

        wanderers.forget(firstId);
        assertEquals(List.of(secondId, thirdId), wanderers.activeIds(id -> true));
        assertEquals(List.of(thirdId), wanderers.activeIds(active::contains));
    }

    @Test
    void hiddenGroupRequiresNonEmptyGroupAndRealObservers() {
        Wanderers wanderers = wanderers(true, 12, 3);
        Citizen member = citizen(UUID.randomUUID(), "Wanderer1");

        assertFalse(wanderers.hiddenGroup(null));
        assertFalse(wanderers.hiddenGroup(List.of()));
        assertFalse(wanderers.hiddenGroup(List.of(member)));
    }

    @Test
    void youngNearbyGroupSkipsVisibilityChecks() {
        Citizen member = citizen(UUID.randomUUID(), "Wanderer1");
        int[] visibilityChecks = {0};
        boolean expired = Wanderers.groupExpires(2_000L, 1_000L, 10_000L, List.of(member),
                true, false,
                citizen -> true,
                citizen -> {
                    visibilityChecks[0]++;
                    return false;
                });
        assertFalse(expired);
        assertEquals(0, visibilityChecks[0]);
    }

    @Test
    void dueGroupWithOneVisibleMemberProtectsWholeGroup() {
        Citizen first = citizen(UUID.randomUUID(), "Wanderer1");
        Citizen second = citizen(UUID.randomUUID(), "Wanderer2");
        Citizen third = citizen(UUID.randomUUID(), "Wanderer3");
        int[] visibilityChecks = {0};
        boolean expired = Wanderers.groupExpires(11_000L, 1_000L, 10_000L,
                List.of(first, second, third), true, false,
                citizen -> true,
                citizen -> {
                    visibilityChecks[0]++;
                    return !citizen.equals(second);
                });
        assertFalse(expired);
        assertEquals(2, visibilityChecks[0]);
    }

    @Test
    void dueAllHiddenGroupExpires() {
        Citizen first = citizen(UUID.randomUUID(), "Wanderer1");
        Citizen second = citizen(UUID.randomUUID(), "Wanderer2");
        int[] visibilityChecks = {0};
        boolean expired = Wanderers.groupExpires(11_000L, 1_000L, 10_000L,
                List.of(first, second), true, false,
                citizen -> true,
                citizen -> {
                    visibilityChecks[0]++;
                    return true;
                });
        assertTrue(expired);
        assertEquals(2, visibilityChecks[0]);
    }

    @Test
    void observerSourceStateControlsExpirationWithoutVisibilityChecks() {
        Citizen member = citizen(UUID.randomUUID(), "Wanderer1");
        assertTrue(Wanderers.groupExpires(2_000L, 1_000L, 10_000L, List.of(member),
                true, true,
                citizen -> {
                    throw new AssertionError("nearby predicate must not be called");
                },
                citizen -> {
                    throw new AssertionError("hidden predicate must not be called");
                }));
        assertFalse(Wanderers.groupExpires(2_000L, 1_000L, 10_000L, List.of(member),
                false, false,
                citizen -> {
                    throw new AssertionError("nearby predicate must not be called");
                },
                citizen -> {
                    throw new AssertionError("hidden predicate must not be called");
                }));
        assertTrue(Wanderers.groupExpires(2_000L, 1_000L, 10_000L, List.of(),
                false, false, null, null));
    }

    @Test
    void expiredKeepsMixedGroupWhenObserversUnavailableAndReportsOnlyMissingMembers() {
        Wanderers wanderers = wanderers(true, 12, 3);
        Citizen present = citizen(UUID.randomUUID(), "Wanderer1");
        Citizen missing = citizen(UUID.randomUUID(), "Wanderer2");
        wanderers.accepted(List.of(present, missing), 1_000L);
        CitizenIndex index = new CitizenIndex();
        index.put(present);

        assertTrue(wanderers.expired(2_000L, index).isEmpty());
        assertEquals(List.of(present.id(), missing.id()), wanderers.activeIds(id -> true));

        wanderers.forget(present.id());
        assertEquals(List.of(missing.id()), wanderers.expired(2_000L, index));
    }

    private static Wanderers wanderers(boolean enabled, int maxCitizens, int groupSize) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommentedConfigurationNode population = root.node("population");
        population.node("enabled").raw(enabled);
        population.node("maxCitizens").raw(maxCitizens);
        population.node("groupSize").raw(groupSize);
        return new Wanderers(root);
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 1f, 2f, 0, 0f, Gait.WALK);
    }
}
