package com.avrix.api.mixins.server;

import com.avrix.api.utils.WeatherPeriodOverrides;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.GameTime;
import zombie.iso.weather.ClimateManager;
import zombie.iso.weather.ClimateManager.ClimateBool;
import zombie.iso.weather.ClimateManager.ClimateFloat;
import zombie.iso.weather.WeatherPeriod;

/**
 * Mixin for {@link ClimateManager} that stops precipitation and restores settings obscured by a weather period.
 */
@Mixin(ClimateManager.class)
public abstract class ClimatePrecipitationMixin implements ClimatePrecipitationAccess {
    @Shadow
    protected ClimateFloat precipitationIntensity;

    @Shadow
    protected ClimateBool precipitationIsSnow;

    @Unique
    private double avrixRainStopHour = Double.NaN;

    @Unique
    private boolean avrixWaitingForClimateTick;

    @Unique
    private boolean avrixNarrowWeatherReset;

    @Unique
    private WeatherPeriodOverrides avrixPeriodOverrides;

    @Unique
    private float avrixForcedRainIntensity = Float.NaN;

    @Unique
    private boolean avrixPreviousIntensityEnabled;

    @Unique
    private float avrixPreviousIntensity;

    @Unique
    private boolean avrixPreviousSnowEnabled;

    @Unique
    private boolean avrixPreviousSnow;

    /**
     * Returns the calculated precipitation type.
     *
     * @return whether the calculated precipitation is snow
     */
    @Shadow
    public abstract boolean getPrecipitationIsSnow();

    /**
     * Forces rain and remembers the admin settings that it temporarily replaces.
     *
     * @param intensity positive, clamped rain intensity to send using the game's weather update
     */
    @Override
    public void avrixStartRain(float intensity) {
        avrixRainStopHour = Double.NaN;
        avrixWaitingForClimateTick = false;
        if (!avrixHasForcedIntensity()) {
            avrixPreviousIntensityEnabled = precipitationIntensity.isEnableAdmin();
            avrixPreviousIntensity = precipitationIntensity.getAdminValue();
        }
        if (!avrixHasForcedLiquidType()) {
            avrixPreviousSnowEnabled = precipitationIsSnow.isEnableAdmin();
            avrixPreviousSnow = precipitationIsSnow.getAdminValue();
        }
        avrixForcedRainIntensity = intensity;
        precipitationIsSnow.setAdminValue(false);
        precipitationIsSnow.setEnableAdmin(true);
        avrixTransmitStartRain(intensity);
    }

    /**
     * Stops liquid precipitation until the underlying rain ends or one in-game hour elapses.
     */
    @Override
    public void avrixSuppressCurrentRain() {
        avrixForcedRainIntensity = Float.NaN;
        avrixRainStopHour = GameTime.getInstance().getWorldAgeHours();
    }

    /**
     * Stops the active weather period and thunder through the normal server broadcast.
     */
    @Override
    public void avrixStopWeather() {
        avrixReleaseForcedRain();
        avrixRainStopHour = Double.NaN;
        avrixWaitingForClimateTick = true;
        avrixNarrowWeatherReset = true;
        try {
            avrixTransmitStopWeather();
        } finally {
            avrixNarrowWeatherReset = false;
        }
    }

    @Unique
    void avrixTransmitStartRain(float intensity) {
        ((ClimateManager) (Object) this).transmitServerStartRain(intensity);
    }

    @Unique
    void avrixTransmitStopWeather() {
        ((ClimateManager) (Object) this).transmitServerStopWeather();
    }

    @Inject(method = "resetOverrides()V", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void avrixRestrictManualWeatherReset(CallbackInfo callback) {
        WeatherPeriodOverrides overrides = avrixPeriodOverrides;
        avrixPeriodOverrides = null;
        if (!avrixNarrowWeatherReset) {
            return;
        }
        avrixNarrowWeatherReset = false;
        if (overrides != null) {
            overrides.restore();
        }
        callback.cancel();
    }

    @WrapOperation(
            method = "update()V",
            at = @At(value = "INVOKE", target = "Lzombie/iso/weather/WeatherPeriod;update(D)V"),
            require = 1,
            allow = 1
    )
    private void avrixTrackWeatherPeriod(WeatherPeriod period, double age, Operation<Void> original) {
        if (!period.isRunning()) {
            original.call(period, age);
            return;
        }
        if (avrixPeriodOverrides == null) {
            avrixPeriodOverrides = new WeatherPeriodOverrides((ClimateManager) (Object) this);
        }
        WeatherPeriodOverrides overrides = avrixPeriodOverrides;
        overrides.beforeUpdate();
        original.call(period, age);
        if (avrixPeriodOverrides == overrides) {
            overrides.afterUpdate();
        }
    }

    @Unique
    private void avrixReleaseForcedRain() {
        if (avrixHasForcedIntensity()) {
            precipitationIntensity.setAdminValue(avrixPreviousIntensity);
            precipitationIntensity.setEnableAdmin(avrixPreviousIntensityEnabled);
        }
        if (avrixHasForcedLiquidType()) {
            precipitationIsSnow.setAdminValue(avrixPreviousSnow);
            precipitationIsSnow.setEnableAdmin(avrixPreviousSnowEnabled);
        }
        avrixForcedRainIntensity = Float.NaN;
    }

    @Unique
    private boolean avrixHasForcedIntensity() {
        return precipitationIntensity.isEnableAdmin()
                && precipitationIntensity.getAdminValue() == avrixForcedRainIntensity;
    }

    @Unique
    private boolean avrixHasForcedLiquidType() {
        return !Float.isNaN(avrixForcedRainIntensity) && precipitationIsSnow.isEnableAdmin()
                && !precipitationIsSnow.getAdminValue();
    }

    @Inject(method = "updateOnTick()V", at = @At("TAIL"), require = 1, allow = 1)
    private void avrixAfterCommandClimateCalculation(CallbackInfo callback) {
        avrixApplyPrecipitationStop();
    }

    @Inject(
            method = "update()V",
            at = @At(value = "INVOKE", target = "Lzombie/iso/weather/ClimateManager;updateValues()V"),
            require = 1,
            allow = 1
    )
    private void avrixBeforeFreshClimateInputs(CallbackInfo callback) {
        avrixWaitingForClimateTick = false;
    }

    @Inject(
            method = "update()V",
            at = @At(value = "INVOKE", target = "Lzombie/iso/weather/ClimateManager;updateWindTick()V"),
            require = 1,
            allow = 1
    )
    private void avrixAfterWorldClimateCalculation(CallbackInfo callback) {
        avrixApplyPrecipitationStop();
    }

    @Unique
    void avrixApplyPrecipitationStop() {
        if (!avrixWaitingForClimateTick && Double.isNaN(avrixRainStopHour)) {
            return;
        }
        if (avrixWaitingForClimateTick) {
            precipitationIntensity.setFinalValue(0.0f);
        } else if (precipitationIntensity.isEnableAdmin()) {
            avrixRainStopHour = Double.NaN;
        } else {
            double elapsed = GameTime.getInstance().getWorldAgeHours() - avrixRainStopHour;
            if (elapsed >= 0.0 && elapsed < 1.0 && precipitationIntensity.getFinalValue() > 0.0f
                    && !getPrecipitationIsSnow()) {
                precipitationIntensity.setFinalValue(0.0f);
            } else {
                avrixRainStopHour = Double.NaN;
            }
        }
    }
}
