package com.avrix.api.placeholders;

import com.avrix.api.utils.FactionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import zombie.characters.BodyDamage.BodyDamage;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

class PlayerPlaceholdersTest {

    @AfterEach
    void resetRegistry() {
        Placeholders.shutdown();
    }

    @Test
    void resolvesPlayerIdentityRoleProgressHealthAndDeathState() {
        IsoPlayer player = mock(IsoPlayer.class);
        Role role = mock(Role.class);
        BodyDamage bodyDamage = mock(BodyDamage.class);
        when(player.getUsername()).thenReturn("Alice");
        when(player.getDisplayName()).thenReturn("Alice the Brave");
        when(player.getOnlineID()).thenReturn((short) 3);
        when(player.getRole()).thenReturn(role);
        when(role.getName()).thenReturn("Moderator");
        when(player.getZombieKills()).thenReturn(42);
        when(player.getHoursSurvived()).thenReturn(12.97);
        when(player.getBodyDamage()).thenReturn(bodyDamage);
        when(bodyDamage.getOverallBodyHealth()).thenReturn(72.6f);
        when(player.isDead()).thenReturn(true);

        PlaceholderContext context = PlaceholderContext.of(player);

        assertThat(Placeholders.resolve(
                "%player_name%|%player_display_name%|%player_online_id%|%player_role%", context))
                .isEqualTo("Alice|Alice the Brave|3|Moderator");
        assertThat(Placeholders.resolve(
                "%player_zombie_kills%|%player_hours_survived%|%player_health%|%player_dead%", context))
                .isEqualTo("42|12|73|true");

        when(player.isDead()).thenReturn(false);

        assertThat(Placeholders.resolve("%player_dead%", context)).isEqualTo("false");
    }

    @Test
    void resolvesFactionNameAndUsesEmptyTextWhenThePlayerHasNoFaction() {
        IsoPlayer player = mock(IsoPlayer.class);
        Faction faction = mock(Faction.class);
        when(faction.getName()).thenReturn("The Crew");

        try (MockedStatic<FactionUtils> factions = mockStatic(FactionUtils.class)) {
            factions.when(() -> FactionUtils.getForPlayer(player)).thenReturn(faction).thenReturn(null);
            PlaceholderContext context = PlaceholderContext.of(player);

            assertThat(Placeholders.resolve("%player_faction%", context)).isEqualTo("The Crew");
            assertThat(Placeholders.resolve("[%player_faction%]", context)).isEqualTo("[]");
            factions.verify(() -> FactionUtils.getForPlayer(player), times(2));
        }
    }

    @Test
    void floorsPlayerCoordinatesToTileIntegers() {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getX()).thenReturn(12.9f);
        when(player.getY()).thenReturn(-3.2f);
        when(player.getZ()).thenReturn(-1.0f);

        assertThat(Placeholders.resolve("%player_x%|%player_y%|%player_z%", PlaceholderContext.of(player)))
                .isEqualTo("12|-4|-1");
    }

    @Test
    void leavesPlayerPlaceholdersUnresolvedWithoutPlayer() {
        String template = "%player_name%|%player_display_name%|%player_online_id%|%player_role%"
                + "|%player_faction%|%player_x%|%player_y%|%player_z%|%player_zombie_kills%"
                + "|%player_hours_survived%|%player_health%|%player_dead%";

        assertThat(Placeholders.resolve(template, PlaceholderContext.empty())).isEqualTo(template);
    }

    @Test
    void leavesMissingRoleDamageAndNonFiniteNumbersUnresolved() {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getOnlineID()).thenReturn((short) -1);
        when(player.getX()).thenReturn(Float.NaN);
        when(player.getY()).thenReturn(Float.POSITIVE_INFINITY);
        when(player.getZ()).thenReturn(Float.NEGATIVE_INFINITY);
        when(player.getHoursSurvived()).thenReturn(Double.NaN);
        String template = "%player_online_id%|%player_role%|%player_x%|%player_y%|%player_z%"
                + "|%player_hours_survived%|%player_health%";

        assertThat(Placeholders.resolve(template, PlaceholderContext.of(player))).isEqualTo(template);
    }

    @Test
    void compiledTemplateReadsUpdatedPlayerValuesAfterMove() {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getX()).thenReturn(10.99f, 11.01f);
        when(player.getY()).thenReturn(5.5f, 6.5f);
        when(player.getZ()).thenReturn(0.2f, -0.2f);
        PlaceholderTemplate template = Placeholders.compile("%player_x%,%player_y%,%player_z%");
        PlaceholderContext context = PlaceholderContext.of(player);

        assertThat(template.resolve(context)).isEqualTo("10,5,0");
        assertThat(template.resolve(context)).isEqualTo("11,6,-1");
    }

    @Test
    void overrideBypassesTheFactionLookup() {
        IsoPlayer player = mock(IsoPlayer.class);

        try (MockedStatic<FactionUtils> factions = mockStatic(FactionUtils.class)) {
            PlaceholderContext context = PlaceholderContext.of(player).with("player_faction", "Overridden");

            assertThat(Placeholders.resolve("%player_faction%", context)).isEqualTo("Overridden");
            factions.verify(() -> FactionUtils.getForPlayer(player), never());
        }
    }
}
