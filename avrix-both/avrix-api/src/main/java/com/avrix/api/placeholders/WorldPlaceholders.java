package com.avrix.api.placeholders;

import com.avrix.api.utils.WorldEnvironmentUtils;
import zombie.core.Core;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerOptions;

import java.util.Map;
import java.util.function.Function;

/**
 * Builtin placeholders that expose the current server, world and weather state.
 * <p>
 * Every placeholder resolves lazily when it is rendered, so creating the builtin map never
 * touches game state. Resolvers read live game objects and must run on the game thread.
 * A placeholder that is unavailable is left unresolved by returning {@code null}.
 */
final class WorldPlaceholders {

    private WorldPlaceholders() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Adds the builtin world and server placeholders to the given map.
     *
     * @param builtins mutable map that receives the builtin resolvers
     */
    static void addTo(Map<String, Function<PlaceholderContext, String>> builtins) {
        builtins.put("server_name", context -> serverName());
        builtins.put("server_max_players", context -> serverMaxPlayers());
        builtins.put("world_name", context -> worldName());
        builtins.put("game_time", context -> gameTime());
        builtins.put("game_date", context -> gameDate());
        builtins.put("game_year", context -> Integer.toString(WorldEnvironmentUtils.getYear()));
        builtins.put("game_month", context -> Integer.toString(WorldEnvironmentUtils.getMonth()));
        builtins.put("game_day", context -> Integer.toString(WorldEnvironmentUtils.getDay()));
        builtins.put("game_hour", context -> Integer.toString(WorldEnvironmentUtils.getHour()));
        builtins.put("game_minute", context -> Integer.toString(WorldEnvironmentUtils.getMinute()));
        builtins.put("weather_temperature", context -> rounded(WorldEnvironmentUtils.getTemperature()));
        builtins.put("weather_wind_kph", context -> rounded(WorldEnvironmentUtils.getWindSpeedKph()));
        builtins.put("weather_raining", context -> Boolean.toString(WorldEnvironmentUtils.isRaining()));
    }

    private static String serverName() {
        ServerOptions options = serverOptions();
        return options == null ? null : options.publicName.getValue();
    }

    private static String serverMaxPlayers() {
        ServerOptions options = serverOptions();
        return options == null ? null : Integer.toString(options.getMaxPlayers());
    }

    private static ServerOptions serverOptions() {
        return GameServer.server ? ServerOptions.getInstance() : null;
    }

    private static String worldName() {
        // A remote client stores the local address, port and user id rather than the server world name.
        if (GameClient.client && !GameServer.server) {
            return null;
        }
        String name = Core.gameSaveWorld();
        return name == null || name.isBlank() ? null : name;
    }

    private static String gameTime() {
        return twoDigits(WorldEnvironmentUtils.getHour()) + ":" + twoDigits(WorldEnvironmentUtils.getMinute());
    }

    private static String gameDate() {
        return WorldEnvironmentUtils.getYear() + "-" + twoDigits(WorldEnvironmentUtils.getMonth())
                + "-" + twoDigits(WorldEnvironmentUtils.getDay());
    }

    private static String twoDigits(int value) {
        return value >= 0 && value < 10 ? "0" + value : Integer.toString(value);
    }

    private static String rounded(float value) {
        return Float.isFinite(value) ? Integer.toString(Math.round(value)) : null;
    }
}
