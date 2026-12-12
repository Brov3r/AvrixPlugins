package com.avrix.api.utils;

import zombie.core.Color;
import zombie.iso.weather.ClimateColorInfo;
import zombie.iso.weather.ClimateManager;
import zombie.iso.weather.ClimateManager.ClimateBool;
import zombie.iso.weather.ClimateManager.ClimateColor;
import zombie.iso.weather.ClimateManager.ClimateFloat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Tracks the ordinary climate slots written during vanilla weather-period updates.
 */
public final class WeatherPeriodOverrides {
    private static final int[] WEATHER_FLOATS = {
        ClimateManager.FLOAT_DESATURATION,
        ClimateManager.FLOAT_GLOBAL_LIGHT_INTENSITY,
        ClimateManager.FLOAT_PRECIPITATION_INTENSITY,
        ClimateManager.FLOAT_TEMPERATURE,
        ClimateManager.FLOAT_FOG_INTENSITY,
        ClimateManager.FLOAT_WIND_INTENSITY,
        ClimateManager.FLOAT_WIND_ANGLE_INTENSITY,
        ClimateManager.FLOAT_CLOUD_INTENSITY,
        ClimateManager.FLOAT_AMBIENT,
        ClimateManager.FLOAT_DAYLIGHT_STRENGTH
    };

    private final List<Slot<?>> slots = new ArrayList<>();

    /**
     * Tracks only the slots the period can write in the supplied climate manager.
     *
     * @param climate authoritative climate manager for the current weather period
     */
    public WeatherPeriodOverrides(ClimateManager climate) {
        for (int id : WEATHER_FLOATS) {
            slots.add(trackFloat(climate.getClimateFloat(id)));
        }
        slots.add(trackColor(climate.getClimateColor(ClimateManager.COLOR_GLOBAL_LIGHT)));
        slots.add(trackColor(climate.getClimateColor(ClimateManager.COLOR_NEW_FOG)));
        slots.add(trackBool(climate.getClimateBool(ClimateManager.BOOL_IS_SNOW)));
    }

    /**
     * Captures any ordinary overrides changed outside the previous weather updates.
     */
    public void beforeUpdate() {
        slots.forEach(Slot::beforeUpdate);
    }

    /**
     * Records the ordinary overrides changed by the current weather update.
     */
    public void afterUpdate() {
        slots.forEach(Slot::afterUpdate);
    }

    /**
     * Restores the preceding values only where the latest weather-period value is still present.
     */
    public void restore() {
        slots.forEach(Slot::restore);
    }

    private static Slot<FloatOverride> trackFloat(ClimateFloat climate) {
        return new Slot<>(
                () -> new FloatOverride(
                        climate.isEnableOverride(), climate.getOverride(), climate.getOverrideInterpolate()),
                state -> {
                    climate.setOverride(state.value(), state.interpolation());
                    climate.setEnableOverride(state.enabled());
                });
    }

    private static Slot<ColorOverride> trackColor(ClimateColor climate) {
        return new Slot<>(
                () -> new ColorOverride(climate.isEnableOverride(), climate.getOverrideInterpolate(),
                        new Color(climate.getOverride().getInterior()), new Color(climate.getOverride().getExterior())),
                state -> {
                    ClimateColorInfo color = new ClimateColorInfo();
                    color.getInterior().set(state.interior());
                    color.getExterior().set(state.exterior());
                    climate.setOverride(color, state.interpolation());
                    climate.setEnableOverride(state.enabled());
                });
    }

    private static Slot<BoolOverride> trackBool(ClimateBool climate) {
        return new Slot<>(
                () -> new BoolOverride(climate.isEnableOverride(), climate.getOverride()),
                state -> {
                    climate.setOverride(state.value());
                    climate.setEnableOverride(state.enabled());
                });
    }

    private record FloatOverride(boolean enabled, float value, float interpolation) {
    }

    private record ColorOverride(boolean enabled, float interpolation, Color interior, Color exterior) {
    }

    private record BoolOverride(boolean enabled, boolean value) {
    }

    private static final class Slot<T> {
        private final Supplier<T> read;
        private final Consumer<T> write;
        private T baseline;
        private T beforeUpdate;
        private T periodValue;

        private Slot(Supplier<T> read, Consumer<T> write) {
            this.read = read;
            this.write = write;
        }

        private void beforeUpdate() {
            beforeUpdate = read.get();
            if (!beforeUpdate.equals(periodValue)) {
                baseline = beforeUpdate;
                periodValue = null;
            }
        }

        private void afterUpdate() {
            T afterUpdate = read.get();
            if (!afterUpdate.equals(beforeUpdate)) {
                periodValue = afterUpdate;
            }
        }

        private void restore() {
            if (periodValue != null && periodValue.equals(read.get())) {
                write.accept(baseline);
            }
        }
    }
}
