package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurvivalOptionsTest {

    @Test
    void defaultsMatchDocumentedValues() {
        SurvivalOptions options = SurvivalOptions.parse(CommentedConfigurationNode.root());

        assertTrue(options.enabled());
        assertEquals(8_000L, options.intervalMillis());
        assertEquals(180_000L, options.memoryTtlMillis());
        assertEquals(64, options.memoryEntries());
        assertEquals(8, options.scanRadius());
        assertEquals(96, options.scanBudget());
        assertEquals(6, options.waitDistance());
        assertEquals(20, options.nightStartHour());
        assertEquals(6, options.nightEndHour());
        assertEquals(60_000L, options.restIntervalMillis());
        assertEquals(8_000L, options.restDurationMillis());
        assertEquals(180_000L, options.needIntervalMillis());
        assertEquals(4, options.socialRadius());
        assertEquals(30_000L, options.socialCooldownMillis());
        assertEquals(0.2, options.socialChance());
        assertEquals(6, options.dangerAvoidDistance());
    }

    @Test
    void valuesClampAndMalformedFieldsFallBackToDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        ConfigurationNode survival = root.node("population").node("survival");
        survival.node("enabled").raw(false);
        survival.node("intervalSeconds").raw(0);
        survival.node("memoryTtlSeconds").raw(999_999);
        survival.node("memoryEntries").raw(1);
        survival.node("scanRadius").raw(99);
        survival.node("scanBudget").raw(1_000);
        survival.node("waitDistance").raw(0);
        survival.node("nightStartHour").raw(30);
        survival.node("nightEndHour").raw(-4);
        survival.node("restIntervalSeconds").raw(9_999);
        survival.node("restDurationSeconds").raw(0);
        survival.node("needIntervalSeconds").raw(999_999);
        survival.node("socialRadius").raw(0);
        survival.node("socialCooldownSeconds").raw(999_999);
        survival.node("socialChance").raw(2.5);
        survival.node("dangerAvoidDistance").raw(99);

        SurvivalOptions options = SurvivalOptions.parse(root);
        assertFalse(options.enabled());
        assertEquals(1_000L, options.intervalMillis());
        assertEquals(86_400_000L, options.memoryTtlMillis());
        assertEquals(4, options.memoryEntries());
        assertEquals(8, options.scanRadius());
        assertEquals(512, options.scanBudget());
        assertEquals(2, options.waitDistance());
        assertEquals(23, options.nightStartHour());
        assertEquals(0, options.nightEndHour());
        assertEquals(3_600_000L, options.restIntervalMillis());
        assertEquals(1_000L, options.restDurationMillis());
        assertEquals(86_400_000L, options.needIntervalMillis());
        assertEquals(1, options.socialRadius());
        assertEquals(86_400_000L, options.socialCooldownMillis());
        assertEquals(1.0, options.socialChance());
        assertEquals(16, options.dangerAvoidDistance());

        survival.node("enabled").raw("false");
        survival.node("intervalSeconds").raw("fast");
        survival.node("socialChance").raw(-3.0);
        SurvivalOptions fallback = SurvivalOptions.parse(root);
        assertTrue(fallback.enabled());
        assertEquals(8_000L, fallback.intervalMillis());
        assertEquals(0.0, fallback.socialChance());

        root.node("population").node("survival").raw("broken");
        SurvivalOptions malformedSection = SurvivalOptions.parse(root);
        assertTrue(malformedSection.enabled());
        assertEquals(8_000L, malformedSection.intervalMillis());
    }
}
