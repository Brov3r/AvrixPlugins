package com.avrix.api.mixins.server;

import com.avrix.api.utils.WeatherPeriodOverrides;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.GameTime;
import zombie.iso.weather.ClimateColorInfo;
import zombie.iso.weather.ClimateManager;
import zombie.iso.weather.ClimateManager.ClimateBool;
import zombie.iso.weather.ClimateManager.ClimateColor;
import zombie.iso.weather.ClimateManager.ClimateFloat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClimatePrecipitationMixinTest {

    private GameTime previousTime;
    private GameTime time;
    private TestClimate climate;

    @BeforeEach
    void setUp() {
        previousTime = GameTime.getInstance();
        time = new GameTime();
        time.setTimeOfDay(13.0f);
        GameTime.setInstance(time);
        climate = new TestClimate();
        climate.precipitationIntensity = new ClimateFloat();
        climate.precipitationIsSnow = new ClimateBool();
    }

    @AfterEach
    void restoreGameTime() {
        GameTime.setInstance(previousTime);
    }

    @Test
    void stopsTheCurrentRainAndLeavesTheNextWetSpellAlone() {
        climate.avrixSuppressCurrentRain();
        assertEquals(0.0f, calculatePrecipitation(0.6f, false));
        assertEquals(0.0f, calculatePrecipitation(0.0f, false));
        assertEquals(0.4f, calculatePrecipitation(0.4f, false));
    }

    @Test
    void continuousRainResumesAtTheOneHourLimit() {
        climate.avrixSuppressCurrentRain();
        time.setTimeOfDay(13.5f);
        assertEquals(0.0f, calculatePrecipitation(0.6f, false));
        time.setTimeOfDay(14.0f);
        assertEquals(0.6f, calculatePrecipitation(0.6f, false));
    }

    @Test
    void suppressionDoesNotStopSnowOrANewAdminRainRequest() {
        climate.avrixSuppressCurrentRain();
        assertEquals(0.6f, calculatePrecipitation(0.6f, true));

        climate.avrixSuppressCurrentRain();
        climate.precipitationIntensity.setEnableAdmin(true);
        assertEquals(0.8f, calculatePrecipitation(0.8f, false));
    }

    @Test
    void fullStopDiscardsResidualSnowAndCanBeCancelledForNewWeather() {
        climate.avrixStopWeather();
        assertEquals(0.0f, calculatePrecipitation(0.6f, true));
        climate.avrixStartRain(0.7f);
        assertEquals(0.7f, calculatePrecipitation(0.7f, false));
    }

    @Test
    void fullStopRestoresPreExistingAdminSnowEvenAfterRepeatedStartRainCalls() {
        climate.precipitationIntensity.setAdminValue(0.3f);
        climate.precipitationIntensity.setEnableAdmin(true);
        climate.precipitationIsSnow.setAdminValue(true);
        climate.precipitationIsSnow.setEnableAdmin(true);

        climate.avrixStartRain(0.8f);
        assertFalse(climate.precipitationIsSnow.getAdminValue());
        climate.avrixStartRain(0.9f);
        climate.avrixStopWeather();

        assertTrue(climate.precipitationIntensity.isEnableAdmin());
        assertEquals(0.3f, climate.precipitationIntensity.getAdminValue());
        assertTrue(climate.precipitationIsSnow.isEnableAdmin());
        assertTrue(climate.precipitationIsSnow.getAdminValue());
        assertEquals(0.0f, calculatePrecipitation(0.3f, true));
    }

    @Test
    void fullStopDoesNotUndoAdminPrecipitationChangesMadeAfterStartRain() {
        climate.avrixStartRain(0.8f);
        climate.precipitationIntensity.setAdminValue(0.4f);
        climate.precipitationIsSnow.setAdminValue(true);

        climate.avrixStopWeather();

        assertTrue(climate.precipitationIntensity.isEnableAdmin());
        assertEquals(0.4f, climate.precipitationIntensity.getAdminValue());
        assertTrue(climate.precipitationIsSnow.isEnableAdmin());
        assertTrue(climate.precipitationIsSnow.getAdminValue());
    }

    @Test
    void activePeriodCleanupRestoresSharedOrdinaryOverridesAndLeavesAdminSettingsEnabled() {
        ClimateManager manager = new ClimateManager();
        WeatherPeriodOverrides overrides = new WeatherPeriodOverrides(manager);
        ClimateFloat visibility = manager.getClimateFloat(ClimateManager.FLOAT_VIEW_DISTANCE);
        visibility.setOverride(30.0f, 1.0f);
        ClimateFloat temperature = manager.getClimateFloat(ClimateManager.FLOAT_TEMPERATURE);
        temperature.setOverride(12.0f, 0.6f);
        ClimateColor light = manager.getClimateColor(ClimateManager.COLOR_GLOBAL_LIGHT);
        ClimateColorInfo pluginLight = new ClimateColorInfo(0.2f, 0.4f, 0.6f, 1.0f);
        light.setOverride(pluginLight, 0.8f);
        temperature.setAdminValue(20.0f);
        temperature.setEnableAdmin(true);

        overrides.beforeUpdate();
        temperature.setOverride(4.0f, 1.0f);
        light.setOverride(new ClimateColorInfo(0.5f, 0.5f, 0.5f, 1.0f), 1.0f);
        manager.getClimateBool(ClimateManager.BOOL_IS_SNOW).setOverride(true);
        overrides.afterUpdate();
        overrides.restore();

        assertTrue(visibility.isEnableOverride());
        assertEquals(30.0f, visibility.getOverride());
        assertTrue(temperature.isEnableOverride());
        assertEquals(12.0f, temperature.getOverride());
        assertEquals(0.6f, temperature.getOverrideInterpolate());
        assertTrue(temperature.isEnableAdmin());
        assertEquals(20.0f, temperature.getAdminValue());
        assertTrue(light.isEnableOverride());
        assertEquals(pluginLight.getExterior(), light.getOverride().getExterior());
        assertEquals(pluginLight.getInterior(), light.getOverride().getInterior());
        assertFalse(manager.getClimateBool(ClimateManager.BOOL_IS_SNOW).isEnableOverride());
    }

    @Test
    void latestExternalOrdinaryOverridesWinBeforeOrAfterAnotherWeatherTick() {
        ClimateManager manager = new ClimateManager();
        WeatherPeriodOverrides overrides = new WeatherPeriodOverrides(manager);
        ClimateFloat temperature = manager.getClimateFloat(ClimateManager.FLOAT_TEMPERATURE);
        ClimateFloat wind = manager.getClimateFloat(ClimateManager.FLOAT_WIND_INTENSITY);

        overrides.beforeUpdate();
        temperature.setOverride(4.0f, 1.0f);
        wind.setOverride(0.5f, 1.0f);
        overrides.afterUpdate();
        temperature.setOverride(13.0f, 0.5f);

        overrides.beforeUpdate();
        temperature.setOverride(5.0f, 1.0f);
        wind.setOverride(0.6f, 1.0f);
        overrides.afterUpdate();
        wind.setOverride(0.2f, 0.8f);
        overrides.restore();

        assertEquals(13.0f, temperature.getOverride());
        assertEquals(0.5f, temperature.getOverrideInterpolate());
        assertEquals(0.2f, wind.getOverride());
        assertEquals(0.8f, wind.getOverrideInterpolate());
    }

    private float calculatePrecipitation(float underlying, boolean snow) {
        climate.precipitationIntensity.setFinalValue(underlying);
        climate.snow = snow;
        climate.avrixApplyPrecipitationStop();
        return climate.precipitationIntensity.getFinalValue();
    }

    private static final class TestClimate extends ClimatePrecipitationMixin {
        private boolean snow;

        @Override
        void avrixTransmitStartRain(float intensity) {
            precipitationIntensity.setAdminValue(intensity);
            precipitationIntensity.setEnableAdmin(true);
        }

        @Override
        void avrixTransmitStopWeather() {
            // The test exercises the settings before the vanilla network broadcast.
        }

        @Override
        public boolean getPrecipitationIsSnow() {
            return snow;
        }
    }
}
