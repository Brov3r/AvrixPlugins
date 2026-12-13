package io.github.brov3r.survivex.reward;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailySettingsTest {

    @Test
    void defaultsCreateAUtcSevenDayCycle() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();

        DailySettings settings = DailySettings.from(root);

        assertEquals(ZoneId.of("UTC"), settings.zone());
        assertEquals(7, settings.cycleLength());
        assertEquals("UTC", root.node("daily", "timezone").getString());
        assertEquals("starter", root.node("daily", "rewards", "1", "kit").getString());
        assertEquals("vip", root.node("daily", "rewards", "7", "kit").getString());
        assertNotNull(settings.rewardFor(1));
        assertNotNull(settings.rewardFor(7));
        assertSame(settings.rewardFor(1), settings.rewardFor(2));
        assertTrue(settings.hasReward(2));
    }

    @Test
    void existingValuesAreNotOverwritten() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("daily", "timezone").raw("Europe/Paris");
        root.node("daily", "rewards", "1", "kit").raw("custom");

        DailySettings settings = DailySettings.from(root);

        assertEquals(ZoneId.of("Europe/Paris"), settings.zone());
        assertEquals(1, settings.cycleLength());
        assertEquals("Europe/Paris", root.node("daily", "timezone").getString());
        assertEquals("custom", root.node("daily", "rewards", "1", "kit").getString());
        assertTrue(root.node("daily", "rewards", "7").virtual());
        assertNotNull(settings.rewardFor(1));
    }

    @Test
    void invalidTimezoneAndRewardFallBackSafely() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("daily", "timezone").raw("Not/AZone");
        root.node("daily", "rewards", "1").raw("broken");

        DailySettings settings = DailySettings.from(root);

        assertEquals(ZoneId.of("UTC"), settings.zone());
        assertEquals(1, settings.cycleLength());
        assertFalse(settings.hasReward(1));
        assertNull(settings.rewardFor(1));
    }

    @Test
    void missingStreakDayUsesTheDayOneReward() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("daily", "rewards", "1", "kit").raw("starter");
        root.node("daily", "rewards", "3", "kit").raw("vip");

        DailySettings settings = DailySettings.from(root);

        assertEquals(3, settings.cycleLength());
        assertSame(settings.rewardFor(1), settings.rewardFor(2));
        assertNotNull(settings.rewardFor(3));
        assertNotSame(settings.rewardFor(1), settings.rewardFor(3));
    }
}
