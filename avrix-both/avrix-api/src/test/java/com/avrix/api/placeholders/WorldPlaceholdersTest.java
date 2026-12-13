package com.avrix.api.placeholders;

import com.avrix.api.utils.WorldEnvironmentUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import zombie.core.Core;
import zombie.core.random.Rand;
import zombie.core.random.RandStandard;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerOptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class WorldPlaceholdersTest {

    private boolean previousServer;
    private boolean previousClient;
    private String previousWorld;
    private MockedStatic<WorldEnvironmentUtils> environment;

    @BeforeAll
    static void initializeServerOptions() {
        // ServerOptions draws IDs while the class initializes, before the game seeds the generator.
        try (MockedStatic<Rand> ignored = mockStatic(Rand.class)) {
            ServerOptions.getInstance();
        }
        RandStandard.INSTANCE.init();
    }

    @BeforeEach
    void setUp() {
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousWorld = Core.gameSaveWorld;
        GameServer.server = false;
        GameClient.client = false;
        Core.gameSaveWorld = "";
        environment = mockStatic(WorldEnvironmentUtils.class);
    }

    @AfterEach
    void restoreGlobals() {
        environment.close();
        GameServer.server = previousServer;
        GameClient.client = previousClient;
        Core.gameSaveWorld = previousWorld;
    }

    @Test
    void serverPlaceholdersResolveOnlyOnAServerAndFollowOptionChanges() {
        ServerOptions options = mock(ServerOptions.class);
        ServerOptions.StringServerOption publicName = mock(ServerOptions.StringServerOption.class);
        when(publicName.getValue()).thenReturn("Avrix Server");
        when(options.getMaxPlayers()).thenReturn(24);
        options.publicName = publicName;

        try (MockedStatic<ServerOptions> serverOptions = mockStatic(ServerOptions.class)) {
            serverOptions.when(ServerOptions::getInstance).thenReturn(options);
            PlaceholderTemplate template = Placeholders.compile("%server_name%|%server_max_players%");

            assertThat(template.resolve(PlaceholderContext.empty()))
                    .isEqualTo("%server_name%|%server_max_players%");

            GameServer.server = true;
            assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("Avrix Server|24");

            when(publicName.getValue()).thenReturn("Renamed Server");
            when(options.getMaxPlayers()).thenReturn(64);
            assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("Renamed Server|64");
        }
    }

    @Test
    void worldNameComesFromTheSaveAndStaysUnresolvedWhenBlankOrOnAClient() {
        Core.gameSaveWorld = "Muldraugh";
        assertThat(Placeholders.resolve("%world_name%", PlaceholderContext.empty())).isEqualTo("Muldraugh");

        GameServer.server = true;
        assertThat(Placeholders.resolve("%world_name%", PlaceholderContext.empty())).isEqualTo("Muldraugh");
        GameServer.server = false;

        GameClient.client = true;
        assertThat(Placeholders.resolve("%world_name%", PlaceholderContext.empty())).isEqualTo("%world_name%");
        GameClient.client = false;

        Core.gameSaveWorld = "";
        assertThat(Placeholders.resolve("%world_name%", PlaceholderContext.empty())).isEqualTo("%world_name%");

        Core.gameSaveWorld = "   ";
        assertThat(Placeholders.resolve("%world_name%", PlaceholderContext.empty())).isEqualTo("%world_name%");
    }

    @Test
    void worldClockUsesPaddedDateTimeAndRawFields() {
        stubClock(2024, 3, 7, 9, 5);

        assertThat(Placeholders.resolve("%game_time%|%game_date%", PlaceholderContext.empty()))
                .isEqualTo("09:05|2024-03-07");
        assertThat(Placeholders.resolve(
                "%game_year%|%game_month%|%game_day%|%game_hour%|%game_minute%", PlaceholderContext.empty()))
                .isEqualTo("2024|3|7|9|5");
    }

    @Test
    void compiledWorldTemplateRendersChangesWithoutRecompilation() {
        stubClock(2024, 1, 2, 3, 4);
        stubWeather(12.6f, 8.4f, true);
        PlaceholderTemplate template = Placeholders.compile(
                "%game_time%|%game_date%|%weather_temperature%|%weather_wind_kph%");
        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("03:04|2024-01-02|13|8");

        stubClock(2024, 11, 23, 18, 59);
        stubWeather(-3.6f, 8.5f, false);
        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("18:59|2024-11-23|-4|9");
    }

    @Test
    void weatherPlaceholdersRoundValuesAndFollowRainState() {
        stubWeather(12.6f, 8.4f, true);
        assertThat(Placeholders.resolve("%weather_temperature%", PlaceholderContext.empty())).isEqualTo("13");
        assertThat(Placeholders.resolve("%weather_wind_kph%", PlaceholderContext.empty())).isEqualTo("8");
        assertThat(Placeholders.resolve("%weather_raining%", PlaceholderContext.empty())).isEqualTo("true");

        stubWeather(-3.6f, 8.5f, false);
        assertThat(Placeholders.resolve("%weather_temperature%", PlaceholderContext.empty())).isEqualTo("-4");
        assertThat(Placeholders.resolve("%weather_wind_kph%", PlaceholderContext.empty())).isEqualTo("9");
        assertThat(Placeholders.resolve("%weather_raining%", PlaceholderContext.empty())).isEqualTo("false");
    }

    @Test
    void contextOverridesTakePrecedenceOverWorldDefaults() {
        stubClock(2024, 3, 7, 9, 5);
        stubWeather(12.6f, 8.4f, true);
        PlaceholderContext context = PlaceholderContext.empty()
                .with("server_name", "Local Server")
                .with("game_time", "midnight")
                .with("game_date", "custom-date")
                .with("weather_temperature", "0")
                .with("weather_raining", "no")
                .with("world_name", "custom-world");

        assertThat(Placeholders.resolve(
                "%server_name%|%game_time%|%game_date%|%weather_temperature%|%weather_raining%|%world_name%",
                context))
                .isEqualTo("Local Server|midnight|custom-date|0|no|custom-world");
        environment.verifyNoInteractions();
    }

    private void stubClock(int year, int month, int day, int hour, int minute) {
        environment.when(WorldEnvironmentUtils::getYear).thenReturn(year);
        environment.when(WorldEnvironmentUtils::getMonth).thenReturn(month);
        environment.when(WorldEnvironmentUtils::getDay).thenReturn(day);
        environment.when(WorldEnvironmentUtils::getHour).thenReturn(hour);
        environment.when(WorldEnvironmentUtils::getMinute).thenReturn(minute);
    }

    private void stubWeather(float temperature, float windKph, boolean raining) {
        environment.when(WorldEnvironmentUtils::getTemperature).thenReturn(temperature);
        environment.when(WorldEnvironmentUtils::getWindSpeedKph).thenReturn(windKph);
        environment.when(WorldEnvironmentUtils::isRaining).thenReturn(raining);
    }
}
