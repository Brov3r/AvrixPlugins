package com.avrix.api.utils;

import com.avrix.api.mixins.server.ClimatePrecipitationAccess;
import com.avrix.api.permissions.PermissionsManager;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoWorld;
import zombie.iso.weather.ClimateManager;
import zombie.iso.weather.ClimateManager.ClimateBool;
import zombie.network.GameClient;
import zombie.network.GameServer;

import java.util.GregorianCalendar;
import java.util.TimeZone;

/**
 * Helpers for world time, calendar and weather.
 * <p>
 * Calendar values exposed by this class are one-based: months are {@code 1-12}
 * and days are {@code 1-31}.
 */
public final class WorldEnvironmentUtils {

    private WorldEnvironmentUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns the current world year.
     *
     * @return world year
     */
    public static int getYear() {
        return GameTime.getInstance().getYear();
    }

    /**
     * Returns the current world month.
     *
     * @return month in the range {@code 1-12}
     */
    public static int getMonth() {
        return GameTime.getInstance().getMonth() + 1;
    }

    /**
     * Returns the current world day of month.
     *
     * @return day in the range {@code 1-31}
     */
    public static int getDay() {
        return GameTime.getInstance().getDayPlusOne();
    }

    /**
     * Returns the current world hour.
     *
     * @return hour in the range {@code 0-23}
     */
    public static int getHour() {
        return GameTime.getInstance().getHour();
    }

    /**
     * Returns the current world minute.
     *
     * @return minute in the range {@code 0-59}
     */
    public static int getMinute() {
        return GameTime.getInstance().getMinutes();
    }

    /**
     * Returns the time of day as a fractional hour.
     *
     * @return time of day, for example {@code 13.5} for 13:30
     */
    public static float getTimeOfDay() {
        return GameTime.getInstance().getTimeOfDay();
    }

    /**
     * Sets the calendar and clock on the single-player or server world thread.
     * Manual changes require an empty server. Clients receive the absolute date on login and
     * infer midnight from the clock moving backwards. A manual jump can create or hide that transition.
     * Changing the clock can affect world-age-based simulation; this method leaves survival counters intact.
     *
     * @param year   world year
     * @param month  month in the range {@code 1-12}
     * @param day    day in the range {@code 1-31}
     * @param hour   hour in the range {@code 0-23}
     * @param minute minute in the range {@code 0-59}
     * @return {@code true} if the clock was set, or {@code false} for invalid input, an unavailable
     *         authoritative world, or a server with active connections
     */
    public static boolean setTime(int year, int month, int day, int hour, int minute) {
        if (!isOnAuthoritativeWorldThread() || (GameServer.server && GameServer.udpEngine != null
                && !GameServer.udpEngine.connections.isEmpty())) {
            return false;
        }
        return applyTime(GameTime.getInstance(), year, month, day, hour, minute);
    }

    static boolean applyTime(GameTime time, int year, int month, int day, int hour, int minute) {
        if (time == null || !isValidDateTime(year, month, day, hour, minute)) {
            return false;
        }

        double requestedHour = hour + minute / 60.0;
        float timeOfDay = (float) requestedHour;
        // The game truncates fractional minutes and counts a night when it advances past exactly 07:00.
        if (timeOfDay < requestedHour || timeOfDay == GameTime.START_OF_NEW_DAY) {
            timeOfDay = Math.nextUp(timeOfDay);
        }
        time.setYear(year);
        time.setMonth(month - 1);
        time.setDay(day - 1);
        if (timeOfDay != time.getTimeOfDay()) {
            time.setLastTimeOfDay(timeOfDay);
            time.lastLastTimeOfDay = timeOfDay;
            time.setTimeOfDay(timeOfDay);
        }
        return true;
    }

    private static boolean isValidDateTime(int year, int month, int day, int hour, int minute) {
        if (year <= 0 || month < 1 || month > 12 || day < 1 || day > 31
                || hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return false;
        }
        // Match the game's GregorianCalendar rules without making dates depend on local DST.
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        calendar.clear();
        calendar.setLenient(false);
        calendar.set(year, month - 1, day, hour, minute);
        try {
            calendar.getTimeInMillis();
            return true;
        } catch (IllegalArgumentException invalidDate) {
            return false;
        }
    }

    /**
     * Sets the world date and time after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param year   world year
     * @param month  month in the range {@code 1-12}
     * @param day    day in the range {@code 1-31}
     * @param hour   hour in the range {@code 0-23}
     * @param minute minute in the range {@code 0-59}
     * @return {@code true} if the actor is allowed and the values were applied
     */
    public static boolean setTime(IsoPlayer actor, int year, int month, int day, int hour, int minute) {
        return PermissionsManager.hasCapability(actor, Capability.ClimateManager)
                && setTime(year, month, day, hour, minute);
    }

    /**
     * Checks whether it is currently raining.
     *
     * @return {@code true} if rain is active
     */
    public static boolean isRaining() {
        ClimateManager climate = getClimate();
        return climate != null && climate.isRaining();
    }

    /**
     * Returns the current rain intensity.
     *
     * @return rain intensity in the range {@code 0-1}, or {@code 0} when it is not raining
     */
    public static float getRainIntensity() {
        ClimateManager climate = getClimate();
        return climate == null ? 0.0f : climate.getRainIntensity();
    }

    /**
     * Returns the current air temperature.
     *
     * @return temperature in degrees Celsius
     */
    public static float getTemperature() {
        ClimateManager climate = getClimate();
        return climate == null ? 0.0f : climate.getTemperature();
    }

    /**
     * Returns the current wind speed.
     *
     * @return wind speed in kilometres per hour
     */
    public static float getWindSpeedKph() {
        ClimateManager climate = getClimate();
        return climate == null ? 0.0f : climate.getWindspeedKph();
    }

    /**
     * Forces liquid precipitation on the server until stopped or replaced by another weather control.
     * An intensity clamped to zero has the same effect as {@link #stopRain()}.
     *
     * @param intensity finite rain intensity, clamped to the range {@code 0-1}
     * @return {@code true} if the server applied the request
     */
    public static boolean startRain(float intensity) {
        if (!Float.isFinite(intensity)) {
            return false;
        }
        if (intensity <= 0.0f) {
            return stopRain();
        }
        ClimateManager climate = getServerClimate();
        if (!(climate instanceof ClimatePrecipitationAccess control)) {
            return false;
        }
        control.avrixStartRain(Math.min(1.0f, intensity));
        return true;
    }

    /**
     * Starts rain after checking the actor's capability.
     *
     * @param actor     player performing the action
     * @param intensity finite rain intensity, clamped to the range {@code 0-1}
     * @return {@code true} if the actor is allowed and the server applied the request
     */
    public static boolean startRain(IsoPlayer actor, float intensity) {
        return PermissionsManager.hasCapability(actor, Capability.StartStopRain)
                && startRain(intensity);
    }

    /**
     * Stops liquid precipitation while keeping snow, wind, and thunder active.
     * Forced rain is released. Any remaining rain is suppressed until the underlying rain ends
     * or one in-game hour elapses, so continuous sandbox or modded weather can resume.
     *
     * @return {@code true} if the server applied the request, including when there was no rain to stop
     */
    public static boolean stopRain() {
        ClimateManager climate = getServerClimate();
        if (!(climate instanceof ClimatePrecipitationAccess control)) {
            return false;
        }
        if (climate.isSnowing()) {
            return true;
        }
        ClimateBool snow = climate.getClimateBool(ClimateManager.BOOL_IS_SNOW);
        if (snow.isEnableAdmin() && !snow.getAdminValue()) {
            snow.setEnableAdmin(false);
        }
        control.avrixSuppressCurrentRain();
        climate.transmitServerStopRain();
        return true;
    }

    /**
     * Stops rain after checking the actor's capability.
     *
     * @param actor player performing the action
     * @return {@code true} if the actor is allowed and the server applied the request
     */
    public static boolean stopRain(IsoPlayer actor) {
        return PermissionsManager.hasCapability(actor, Capability.StartStopRain) && stopRain();
    }

    /**
     * Stops the current weather period and thunder and releases rain forced by {@link #startRain(float)}.
     * Restores ordinary overrides that the weather period replaced. Other admin and modded settings
     * remain active; independently forced precipitation can resume on the next climate tick.
     *
     * @return {@code true} if the server applied the request
     */
    public static boolean stopWeather() {
        ClimateManager climate = getServerClimate();
        if (!(climate instanceof ClimatePrecipitationAccess control)) {
            return false;
        }
        control.avrixStopWeather();
        return true;
    }

    /**
     * Stops the current weather period and thunder after checking the actor's capability.
     *
     * @param actor player performing the action
     * @return {@code true} if the actor is allowed and the server applied the request
     */
    public static boolean stopWeather(IsoPlayer actor) {
        return PermissionsManager.hasCapability(actor, Capability.StartStopRain) && stopWeather();
    }

    static boolean isOnAuthoritativeWorldThread() {
        if (GameClient.client || Thread.currentThread() != (GameServer.server ? GameServer.mainThread
                : GameWindow.gameThread)) {
            return false;
        }
        return IsoWorld.instance != null && IsoWorld.instance.currentCell != null;
    }

    private static ClimateManager getServerClimate() {
        return GameServer.server && GameServer.udpEngine != null && isOnAuthoritativeWorldThread()
                ? getClimate() : null;
    }

    /**
     * Resolves the current climate manager.
     *
     * @return the game's current climate manager
     */
    private static ClimateManager getClimate() {
        return ClimateManager.getInstance();
    }
}
