package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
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
}
