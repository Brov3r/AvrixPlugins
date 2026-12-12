package com.avrix.api.utils;

import com.avrix.api.mixins.server.ClimatePrecipitationAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.iso.weather.ClimateManager;
import zombie.iso.weather.ClimateManager.ClimateBool;
import zombie.network.GameClient;
import zombie.network.GameServer;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class WorldEnvironmentUtilsTest {

    private GameTime previousTime;
    private IsoWorld previousWorld;
    private UdpEngine previousEngine;
    private Thread previousServerThread;
    private Thread previousGameThread;
    private boolean previousServer;
    private boolean previousClient;

    @BeforeEach
    void setUp() {
        previousTime = GameTime.getInstance();
        previousWorld = IsoWorld.instance;
        previousEngine = GameServer.udpEngine;
        previousServerThread = GameServer.mainThread;
        previousGameThread = GameWindow.gameThread;
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        GameClient.client = false;
        GameServer.server = false;
        GameServer.udpEngine = null;
        GameTime.setInstance(new GameTime());
    }

    @AfterEach
    void restoreGameState() {
        GameTime.setInstance(previousTime);
        IsoWorld.instance = previousWorld;
        GameServer.udpEngine = previousEngine;
        GameServer.mainThread = previousServerThread;
        GameWindow.gameThread = previousGameThread;
        GameServer.server = previousServer;
        GameClient.client = previousClient;
    }

    @Test
    void everyMinuteRoundTripsThroughTheVanillaClock() {
        for (int hour = 0; hour < 24; hour++) {
            for (int minute = 0; minute < 60; minute++) {
                assertTrue(WorldEnvironmentUtils.applyTime(GameTime.getInstance(), 2024, 2, 29, hour, minute));
                assertEquals(hour, WorldEnvironmentUtils.getHour());
                assertEquals(minute, WorldEnvironmentUtils.getMinute(), "Minute at " + hour + ":" + minute);
            }
        }
    }

    @Test
    void everyDateInCommonAndLeapYearsRoundTrips() {
        LocalDate limit = LocalDate.of(2001, 1, 1);
        for (LocalDate date = LocalDate.of(1999, 1, 1); date.isBefore(limit); date = date.plusDays(1)) {
            assertTrue(WorldEnvironmentUtils.applyTime(
                    GameTime.getInstance(), date.getYear(), date.getMonthValue(), date.getDayOfMonth(), 0, 0));
            assertEquals(date, readDate());
        }
    }

    @Test
    void invalidDatesAndClockFieldsLeaveTheCalendarAndClockUntouched() {
        GameTime time = GameTime.getInstance();
        assertTrue(WorldEnvironmentUtils.applyTime(time, 2024, 2, 29, 13, 1));
        int[][] invalid = {
            {2024, 2, 30, 13, 1}, {1900, 2, 29, 13, 1}, {2024, 4, 31, 13, 1},
            {2024, 0, 1, 13, 1}, {2024, 13, 1, 13, 1}, {2024, 3, 0, 13, 1},
            {0, 3, 1, 13, 1}, {Integer.MAX_VALUE, 3, 1, 13, 1},
            {2024, 3, 1, -1, 1}, {2024, 3, 1, 24, 1}, {2024, 3, 1, 13, -1}, {2024, 3, 1, 13, 60}
        };
        for (int[] fields : invalid) {
            assertFalse(WorldEnvironmentUtils.applyTime(time, fields[0], fields[1], fields[2], fields[3], fields[4]));
        }
        assertEquals(LocalDate.of(2024, 2, 29), readDate());
        assertEquals(13, WorldEnvironmentUtils.getHour());
        assertEquals(1, WorldEnvironmentUtils.getMinute());
    }

    @Test
    void singlePlayerCanSetDateAndDawnWithoutChangingSurvivalCounters() {
        loadWorld();
        GameWindow.gameThread = Thread.currentThread();
        GameTime time = GameTime.getInstance();
        time.setNightsSurvived(12);
        time.setTimeOfDay(23.0f);

        assertTrue(WorldEnvironmentUtils.setTime(2024, 2, 29, 7, 0));

        assertEquals(LocalDate.of(2024, 2, 29), readDate());
        assertEquals(0, time.getMinutes());
        assertTrue(time.getTimeOfDay() > GameTime.START_OF_NEW_DAY);
        assertEquals(time.getTimeOfDay(), time.getLastTimeOfDay());
        assertEquals(time.getTimeOfDay(), time.lastLastTimeOfDay);
        assertEquals(12, time.getNightsSurvived());
    }

    @Test
    void rejectsClockJumpsWithConnectionsAndAcceptsThemWhenTheServerIsEmpty() throws ReflectiveOperationException {
        startServer();
        List<UdpConnection> connections = new ArrayList<>();
        Field field = UdpEngine.class.getField("connections");
        field.setAccessible(true);
        field.set(GameServer.udpEngine, connections);
        assertTrue(WorldEnvironmentUtils.setTime(2024, 2, 29, 0, 0));

        connections.add(mock(UdpConnection.class));
        assertFalse(WorldEnvironmentUtils.setTime(2024, 2, 29, 23, 59));
        assertFalse(WorldEnvironmentUtils.setTime(2024, 3, 1, 0, 0));
        assertEquals(LocalDate.of(2024, 2, 29), readDate());
        assertEquals(0.0f, WorldEnvironmentUtils.getTimeOfDay());

        connections.clear();
        assertTrue(WorldEnvironmentUtils.setTime(2024, 3, 1, 0, 0));
        assertEquals(LocalDate.of(2024, 3, 1), readDate());
    }

    @Test
    void multiplayerClientCannotSetItsLocalClock() {
        loadWorld();
        GameWindow.gameThread = Thread.currentThread();
        GameClient.client = true;
        float oldTime = WorldEnvironmentUtils.getTimeOfDay();

        assertFalse(WorldEnvironmentUtils.setTime(2024, 2, 29, 13, 1));
        assertEquals(oldTime, WorldEnvironmentUtils.getTimeOfDay());
    }

    @Test
    void startRainRejectsNonFiniteIntensityAndClampsTheValuePassedToTheWeatherControl() {
        startServer();
        ClimateManager previous = ClimateManager.getInstance();
        ClimateManager climate = mock(ClimateManager.class, withSettings().extraInterfaces(ClimatePrecipitationAccess.class));
        ClimateManager.setInstance(climate);
        try {
            assertFalse(WorldEnvironmentUtils.startRain(Float.NaN));
            verifyNoInteractions(climate);
            assertTrue(WorldEnvironmentUtils.startRain(2.0f));

            verify((ClimatePrecipitationAccess) climate).avrixStartRain(1.0f);
        } finally {
            ClimateManager.setInstance(previous);
        }
    }

    @Test
    void stoppingRainReleasesTheLiquidOverrideAndStoppingWeatherDoesNotResetAdminOrModdedLayers() {
        startServer();
        ClimateManager previous = ClimateManager.getInstance();
        ClimateManager climate = mock(ClimateManager.class, withSettings().extraInterfaces(ClimatePrecipitationAccess.class));
        ClimateBool snow = mock(ClimateBool.class);
        when(climate.getClimateBool(ClimateManager.BOOL_IS_SNOW)).thenReturn(snow);
        when(snow.isEnableAdmin()).thenReturn(true);
        ClimateManager.setInstance(climate);
        try {
            assertTrue(WorldEnvironmentUtils.stopRain());
            assertTrue(WorldEnvironmentUtils.stopWeather());

            InOrder calls = inOrder(climate, snow);
            calls.verify(snow).setEnableAdmin(false);
            calls.verify((ClimatePrecipitationAccess) climate).avrixSuppressCurrentRain();
            calls.verify(climate).transmitServerStopRain();
            calls.verify((ClimatePrecipitationAccess) climate).avrixStopWeather();
            verify(climate, never()).resetAdmin();
            verify(climate, never()).resetModded();
        } finally {
            ClimateManager.setInstance(previous);
        }
    }

    private static LocalDate readDate() {
        return LocalDate.of(WorldEnvironmentUtils.getYear(), WorldEnvironmentUtils.getMonth(), WorldEnvironmentUtils.getDay());
    }

    private static void loadWorld() {
        IsoWorld.instance = mock(IsoWorld.class);
        IsoWorld.instance.currentCell = mock(IsoCell.class);
    }

    private static void startServer() {
        loadWorld();
        GameServer.server = true;
        GameServer.mainThread = Thread.currentThread();
        GameServer.udpEngine = mock(UdpEngine.class);
    }
}
