package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.utils.WorldEnvironmentUtils;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.GameTime;
import zombie.SandboxOptions;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.math.PZMath;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkLevel;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.weather.ClimateForecaster;
import zombie.iso.weather.ClimateForecaster.DayForecast;
import zombie.iso.weather.ClimateManager;
import zombie.network.ServerMap;

import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registers the world commands that report weather, time, chunk and world details and JVM metrics,
 * change the clock, run a countdown and trigger thunder.
 */
public final class WorldCommands {
    private static final String PERMISSION_WEATHER = "survivex.weather";
    private static final String PERMISSION_TIME = "survivex.time";
    private static final String PERMISSION_TIME_SET = "survivex.time.set";
    private static final String PERMISSION_THUNDER = "survivex.thunder";
    private static final String PERMISSION_UPTIME = "survivex.uptime";
    private static final String PERMISSION_PERFORMANCE = "survivex.performance";
    private static final String PERMISSION_CHUNK_INFO = "survivex.chunkinfo";
    private static final String PERMISSION_WORLD_INFO = "survivex.worldinfo";
    private static final String PERMISSION_DAY = "survivex.day";
    private static final String PERMISSION_NIGHT = "survivex.night";
    private static final String NODE_WORLD = "world";
    private static final String NODE_DAY_HOUR = "day-hour";
    private static final String NODE_NIGHT_HOUR = "night-hour";
    private static final int DEFAULT_DAY_HOUR = 8;
    private static final int DEFAULT_NIGHT_HOUR = 22;
    private static final Pattern CLOCK_PATTERN = Pattern.compile("([01]\\d|2[0-3]):([0-5]\\d)");

    /**
     * Prevents instantiation of the static registration entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private WorldCommands() {
        throw new UnsupportedOperationException("This is an entrypoint class and cannot be instantiated.");
    }

    /**
     * Registers the weather, time, uptime, performance, chunk, world, day, night, countdown, thunder
     * and restart commands with their localized messages.
     *
     * @param book command book that owns registration, configuration and translations
     */
    public static void register(CommandBook book) {
        ensureTimeDefaults(book);
        Map<String, String> defaults = new LinkedHashMap<>(worldMessages());
        defaults.putAll(CountdownCommand.messages());
        defaults.putAll(Restart.messages());
        book.messages(defaults);
        book.add("weather", "forecast", "weather [now|forecast [0|1]]", PERMISSION_WEATHER, 0,
                context -> weather(book, context));
        book.add("time", "clock", "time [get|set <HH:mm>]", PERMISSION_TIME, 0,
                context -> time(book, context));
        book.add("thunder", "rumble", "thunder [user]", PERMISSION_THUNDER, 0,
                context -> thunder(book, context));
        book.add("uptime", "up", "uptime", PERMISSION_UPTIME, 0,
                context -> uptime(book, context));
        book.add("performance", "perf", "performance", PERMISSION_PERFORMANCE, 0,
                context -> performance(book, context));
        book.add("chunkinfo", "chi", "chunkinfo", PERMISSION_CHUNK_INFO, 0,
                context -> chunkInfo(book, context));
        book.add("worldinfo", "wi", "worldinfo", PERMISSION_WORLD_INFO, 0,
                context -> worldInfo(book, context));
        book.add("day", "daytime", "day", PERMISSION_DAY, 0,
                context -> day(book, context));
        book.add("night", "nighttime", "night", PERMISSION_NIGHT, 0,
                context -> night(book, context));
        CountdownCommand.register(book);
        Restart.register(book);
    }

    /**
     * Materializes the configurable day and night hours so administrators can edit them.
     *
     * @param book command book that owns the configuration tree
     */
    private static void ensureTimeDefaults(CommandBook book) {
        configuredHour(book, NODE_DAY_HOUR, DEFAULT_DAY_HOUR);
        configuredHour(book, NODE_NIGHT_HOUR, DEFAULT_NIGHT_HOUR);
    }

    /**
     * Reads a configured hour, writing the fallback when the setting is absent.
     *
     * @param book     command book that owns the configuration tree
     * @param key      hour setting under the {@code world} section
     * @param fallback hour used when the setting is absent or outside {@code 0-23}
     * @return configured hour in the range {@code 0-23}
     */
    static int configuredHour(CommandBook book, String key, int fallback) {
        CommentedConfigurationNode node = book.root().node(NODE_WORLD, key);
        if (node.virtual()) {
            node.raw(fallback);
        }
        Object raw = node.raw();
        if (raw instanceof Number number) {
            double numeric = number.doubleValue();
            if (Double.isFinite(numeric) && numeric == Math.floor(numeric)) {
                long value = number.longValue();
                if (value >= 0L && value <= 23L) {
                    return (int) value;
                }
            }
        }
        return fallback;
    }

    /**
     * Builds the message defaults used by the world commands.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> worldMessages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("world-weather-now",
                "Weather now: raining {0}, intensity {1}, wind {2} km/h, temperature {3} C.");
        defaults.put("world-weather-forecast",
                "{0} forecast: temperature {1} to {2} C, storm {3}, snow {4}, fog {5}.");
        defaults.put("world-weather-unavailable", "The weather report is not available right now.");
        defaults.put("world-weather-today", "Today");
        defaults.put("world-weather-tomorrow", "Tomorrow");
        defaults.put("world-yes", "yes");
        defaults.put("world-no", "no");
        defaults.put("world-time-report", "World time is {0} on {1}/{2}/{3}.");
        defaults.put("world-time-set", "World clock set to {0}.");
        defaults.put("world-time-invalid", "Invalid time \"{0}\". Use strict 24-hour HH:mm, for example 09:30.");
        defaults.put("world-time-locked",
                "The world clock was not changed. Avrix only allows setting the time while the server has no "
                        + "active connections; empty the server and try again.");
        defaults.put("world-thunder-done", "Thunder triggered at the position of {0}.");
        defaults.put("world-thunder-console", "Pass a player name when running this command from the console.");
        defaults.put("world-weather-usage", "Usage: /{0}");
        defaults.put("world-time-usage", "Usage: /{0}");
        defaults.put("world-thunder-usage", "Usage: /{0}");
        defaults.put("world-uptime-report", "Server uptime: {0}.");
        defaults.put("world-uptime-usage", "Usage: /{0}");
        defaults.put("world-performance-report",
                "JVM performance: uptime {0}; heap used {1}, committed {2}, max {3}; "
                        + "process CPU {4}; system CPU {5}; threads {6}; GC {7} collection(s) in {8} ms.");
        defaults.put("world-performance-unavailable", "n/a");
        defaults.put("world-performance-unlimited", "unlimited");
        defaults.put("world-performance-usage", "Usage: /{0}");
        defaults.put("world-chunk-report",
                "Chunk {0},{1} covers tiles {2}..{3}, {4}..{5} at levels {6}..{7}: players {8}, "
                        + "zombies {9}, vehicles {10}, corpses {11}, floor items {12}.");
        defaults.put("world-chunk-unavailable", "Your current chunk is not loaded.");
        defaults.put("world-info-report",
                "World {0} | date {1}/{2}/{3} | time {4} | age {5} day(s) | water {6} | electricity {7} | "
                        + "weather: raining {8}, intensity {9}, wind {10} km/h, temperature {11} C.");
        defaults.put("world-info-unknown", "unknown");
        defaults.put("world-info-unavailable", "The world information is not available right now.");
        defaults.put("world-info-on", "on");
        defaults.put("world-info-off", "off");
        defaults.put("world-day-set", "Day time set to {0}.");
        defaults.put("world-day-usage", "Usage: /{0}");
        defaults.put("world-night-set", "Night time set to {0}.");
        defaults.put("world-night-usage", "Usage: /{0}");
        return defaults;
    }

    /**
     * Reports current conditions or a daily forecast.
     * <p>
     * A bare command reports current conditions, which is also the {@code now} form.
     * The {@code forecast} form accepts an optional offset where {@code 0} is today
     * and {@code 1} is tomorrow; the short {@code 0}/{@code 1} form is equivalent.
     * Extra arguments are rejected with the usage text.
     *
     * @param book    command book used for translations and usage text
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private static String weather(CommandBook book, CommandContext context) {
        if (context.length() == 0) {
            return currentWeather(book);
        }
        String action = context.getString(0, "").toLowerCase(Locale.ROOT);
        if ("now".equals(action) && context.length() == 1) {
            return currentWeather(book);
        }
        if ("0".equals(action) && context.length() == 1) {
            return forecast(book, 0);
        }
        if ("1".equals(action) && context.length() == 1) {
            return forecast(book, 1);
        }
        if ("forecast".equals(action)) {
            if (context.length() == 1) {
                return forecast(book, 1);
            }
            if (context.length() == 2) {
                String offset = context.getString(1, "");
                if ("0".equals(offset)) {
                    return forecast(book, 0);
                }
                if ("1".equals(offset)) {
                    return forecast(book, 1);
                }
            }
        }
        return book.text("world-weather-usage", book.syntax("weather"));
    }

    /**
     * Reports the immediate rain, wind and temperature values of the running world.
     *
     * @param book command book used for translations
     * @return localized current weather summary
     */
    private static String currentWeather(CommandBook book) {
        return book.text("world-weather-now",
                yesNo(book, WorldEnvironmentUtils.isRaining()),
                formatValue(WorldEnvironmentUtils.getRainIntensity()),
                formatValue(WorldEnvironmentUtils.getWindSpeedKph()),
                formatValue(WorldEnvironmentUtils.getTemperature()));
    }

    /**
     * Builds the localized forecast summary for the requested day offset.
     *
     * @param book   command book used for translations
     * @param offset forecast offset, {@code 0} for today and {@code 1} for tomorrow
     * @return localized forecast summary or an unavailable message
     */
    private static String forecast(CommandBook book, int offset) {
        DayForecast forecast = getForecast(offset);
        if (forecast == null) {
            return book.text("world-weather-unavailable");
        }
        return book.text("world-weather-forecast",
                book.fragment(offset == 0 ? "world-weather-today" : "world-weather-tomorrow"),
                formatValue(forecast.getTemperature().getTotalMin()),
                formatValue(forecast.getTemperature().getTotalMax()),
                yesNo(book, forecast.isHasStorm()),
                yesNo(book, forecast.isChanceOnSnow()),
                yesNo(book, forecast.isHasFog()));
    }

    /**
     * Resolves a daily forecast from the climate forecaster.
     *
     * @param offset day offset, {@code 0} for today and {@code 1} for tomorrow
     * @return forecast entry, or {@code null} when the climate or forecaster is unavailable
     */
    private static DayForecast getForecast(int offset) {
        ClimateManager climate = ClimateManager.getInstance();
        if (climate == null) {
            return null;
        }
        ClimateForecaster forecaster = climate.getClimateForecaster();
        return forecaster == null ? null : forecaster.getForecast(offset);
    }

    /**
     * Reports the world clock or sets it to a strict 24-hour value.
     *
     * @param book    command book used for translations, permissions and usage text
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private static String time(CommandBook book, CommandContext context) {
        String action = context.getString(0, "get").toLowerCase(Locale.ROOT);
        if ("get".equals(action)) {
            return context.length() > 1
                    ? book.text("world-time-usage", book.syntax("time"))
                    : currentTime(book);
        }
        if (!"set".equals(action) || context.length() != 2) {
            return book.text("world-time-usage", book.syntax("time"));
        }
        if (!book.allowed(context, PERMISSION_TIME_SET)) {
            return book.text("denied");
        }
        String value = context.getString(1, "");
        Optional<LocalTime> requested = parseClock(value);
        if (requested.isEmpty()) {
            return book.text("world-time-invalid", value);
        }
        return applyTime(book, requested.get(), "world-time-set");
    }

    /**
     * Reports the current world date and clock.
     *
     * @param book command book used for translations
     * @return localized date and time summary
     */
    private static String currentTime(CommandBook book) {
        return book.text("world-time-report",
                formatClock(WorldEnvironmentUtils.getHour(), WorldEnvironmentUtils.getMinute()),
                WorldEnvironmentUtils.getDay(),
                WorldEnvironmentUtils.getMonth(),
                WorldEnvironmentUtils.getYear());
    }

    /**
     * Applies a clock value to the current world date.
     *
     * @param book       command book used for translations
     * @param requested  validated time of day
     * @param successKey message key reported after a successful change
     * @return localized success or rejection reply
     */
    private static String applyTime(CommandBook book, LocalTime requested, String successKey) {
        boolean applied = WorldEnvironmentUtils.setTime(
                WorldEnvironmentUtils.getYear(),
                WorldEnvironmentUtils.getMonth(),
                WorldEnvironmentUtils.getDay(),
                requested.getHour(),
                requested.getMinute());
        if (!applied) {
            return book.text("world-time-locked");
        }
        return book.text(successKey, formatClock(requested.getHour(), requested.getMinute()));
    }

    /**
     * Reports the uptime of the running JVM process.
     *
     * @param book    command book used for translations and usage text
     * @param context execution context of the sender
     * @return localized uptime summary or the usage text
     */
    private static String uptime(CommandBook book, CommandContext context) {
        if (context.length() > 0) {
            return book.text("world-uptime-usage", book.syntax("uptime"));
        }
        return book.text("world-uptime-report", JvmMetrics.formatDuration(JvmMetrics.uptimeMillis()));
    }

    /**
     * Reports the live JVM memory, CPU, thread and garbage collection values.
     *
     * @param book    command book used for translations and usage text
     * @param context execution context of the sender
     * @return localized performance summary or the usage text
     */
    private static String performance(CommandBook book, CommandContext context) {
        if (context.length() > 0) {
            return book.text("world-performance-usage", book.syntax("performance"));
        }
        JvmMetrics.Snapshot snapshot = JvmMetrics.snapshot();
        Object maxMemory = snapshot.maxBytes() >= JvmMetrics.UNLIMITED_THRESHOLD
                ? book.fragment("world-performance-unlimited")
                : JvmMetrics.formatBytes(snapshot.maxBytes());
        return book.text("world-performance-report",
                JvmMetrics.formatDuration(snapshot.uptimeMillis()),
                JvmMetrics.formatBytes(snapshot.usedBytes()),
                JvmMetrics.formatBytes(snapshot.committedBytes()),
                maxMemory,
                cpu(book, snapshot.processCpuLoad()),
                cpu(book, snapshot.systemCpuLoad()),
                snapshot.threadCount(),
                snapshot.gcCount(),
                snapshot.gcTimeMillis());
    }

    /**
     * Formats a CPU load or substitutes the configured placeholder when the value is unavailable.
     *
     * @param book command book used for translations
     * @param load CPU load in the range {@code 0-1}, or a negative value when unavailable
     * @return trusted localized percentage text or the unavailable fragment
     */
    private static Object cpu(CommandBook book, double load) {
        if (load < 0.0 || Double.isNaN(load)) {
            return book.fragment("world-performance-unavailable");
        }
        return JvmMetrics.formatPercent(load);
    }

    /**
     * Reports the loaded chunk under the sender with its tile bounds, levels and contents.
     * <p>
     * The chunk is resolved from the sender position without loading or scanning the wider world.
     * Arguments are rejected before any world object is read.
     *
     * @param book    command book used for translations and usage text
     * @param context execution context of the sender
     * @return localized chunk summary, usage, player-only or unavailable reply
     */
    static String chunkInfo(CommandBook book, CommandContext context) {
        if (context.length() > 0) {
            return book.usage("chunkinfo");
        }
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        IsoChunk chunk = loadedChunk(chunkCoordinate(PZMath.fastfloor(player.getX())),
                chunkCoordinate(PZMath.fastfloor(player.getY())));
        if (chunk == null || !chunk.loaded) {
            return book.text("world-chunk-unavailable");
        }
        Counts counts = countChunk(chunk);
        return chunkReport(book, chunkBounds(chunk.wx, chunk.wy), chunk.getMinLevel(), chunk.getMaxLevel(),
                counts.players(), counts.zombies(), chunk.vehicles.size(), counts.corpses(), counts.items());
    }

    /**
     * Reports the world name, date, clock, age, utilities and current weather.
     * <p>
     * Arguments are rejected before any world object is read. The command works from the console.
     *
     * @param book    command book used for translations and usage text
     * @param context execution context of the sender
     * @return localized world summary, usage or unavailable reply
     */
    static String worldInfo(CommandBook book, CommandContext context) {
        if (context.length() > 0) {
            return book.usage("worldinfo");
        }
        IsoWorld world = IsoWorld.instance;
        GameTime time = GameTime.getInstance();
        SandboxOptions options = SandboxOptions.instance;
        if (world == null || time == null || options == null) {
            return book.text("world-info-unavailable");
        }
        double ageDays = time.getWorldAgeDaysSinceBegin();
        boolean waterOn = ageDays < options.getWaterShutModifier();
        String worldName = world.getWorld();
        Object name = worldName == null || worldName.isBlank()
                ? book.fragment("world-info-unknown")
                : worldName;
        return worldReport(book, name, WorldEnvironmentUtils.getDay(), WorldEnvironmentUtils.getMonth(),
                WorldEnvironmentUtils.getYear(), WorldEnvironmentUtils.getHour(), WorldEnvironmentUtils.getMinute(),
                ageDays, waterOn, world.isHydroPowerOn(), WorldEnvironmentUtils.isRaining(),
                WorldEnvironmentUtils.getRainIntensity(), WorldEnvironmentUtils.getWindSpeedKph(),
                WorldEnvironmentUtils.getTemperature());
    }

    /**
     * Resolves the loaded chunk at world chunk coordinates without requesting a load.
     *
     * @param chunkX world chunk coordinate on the X axis
     * @param chunkY world chunk coordinate on the Y axis
     * @return loaded or loading chunk, or {@code null} when no chunk is available
     */
    private static IsoChunk loadedChunk(int chunkX, int chunkY) {
        ServerMap map = ServerMap.instance;
        return map == null ? null : map.getChunk(chunkX, chunkY);
    }

    /**
     * Counts the loaded player, zombie, corpse and floor-item objects of one chunk.
     *
     * @param chunk loaded chunk to inspect
     * @return object counts for the chunk
     */
    private static Counts countChunk(IsoChunk chunk) {
        int players = 0;
        int zombies = 0;
        int corpses = 0;
        int items = 0;
        for (int level = chunk.getMinLevel(); level <= chunk.getMaxLevel(); level++) {
            IsoChunkLevel data = chunk.getLevelData(level);
            if (data == null) {
                continue;
            }
            for (IsoGridSquare square : data.squares) {
                if (square == null) {
                    continue;
                }
                items += square.getWorldObjects().size();
                for (IsoMovingObject object : square.getMovingObjects()) {
                    if (object instanceof IsoPlayer player) {
                        if (!player.isAnimal()) {
                            players++;
                        }
                    } else if (object instanceof IsoZombie) {
                        zombies++;
                    }
                }
                for (IsoMovingObject object : square.getStaticMovingObjects()) {
                    if (object instanceof IsoDeadBody) {
                        corpses++;
                    }
                }
            }
        }
        return new Counts(players, zombies, corpses, items);
    }

    /**
     * Converts a tile coordinate to its world chunk coordinate.
     *
     * @param tile tile coordinate on one axis
     * @return floor-divided chunk coordinate, including negative tiles
     */
    static int chunkCoordinate(int tile) {
        return Math.floorDiv(tile, 8);
    }

    /**
     * Computes the inclusive tile bounds of one 8x8 world chunk.
     *
     * @param chunkX world chunk coordinate on the X axis
     * @param chunkY world chunk coordinate on the Y axis
     * @return inclusive tile bounds of the chunk
     */
    static ChunkBounds chunkBounds(int chunkX, int chunkY) {
        int minX = chunkX * 8;
        int minY = chunkY * 8;
        return new ChunkBounds(chunkX, chunkY, minX, minX + 7, minY, minY + 7);
    }

    /**
     * Formats the reported bounds, levels and contents of one chunk.
     *
     * @param book      command book used for translations
     * @param bounds    chunk coordinates and inclusive tile bounds
     * @param minLevel  lowest loaded level of the chunk
     * @param maxLevel  highest loaded level of the chunk
     * @param players   real players on the chunk squares
     * @param zombies   loaded zombies in the chunk
     * @param vehicles  loaded vehicles in the chunk
     * @param corpses   loaded corpses in the chunk
     * @param floorItems loose floor items in the chunk
     * @return localized chunk summary
     */
    static String chunkReport(CommandBook book, ChunkBounds bounds, int minLevel, int maxLevel,
                              int players, int zombies, int vehicles, int corpses, int floorItems) {
        return book.text("world-chunk-report", bounds.chunkX(), bounds.chunkY(), bounds.minTileX(),
                bounds.maxTileX(), bounds.minTileY(), bounds.maxTileY(), minLevel, maxLevel, players, zombies,
                vehicles, corpses, floorItems);
    }

    /**
     * Formats the world name, date, clock, age, utility states and current weather.
     *
     * @param book          command book used for translations
     * @param worldName     trusted world name or trusted fallback fragment
     * @param day           day of month
     * @param month         month of year
     * @param year          in-game year
     * @param hour          hour of day
     * @param minute        minute of hour
     * @param ageDays       world age in days
     * @param waterOn       whether piped water is supplied
     * @param electricityOn whether the electricity grid is powered
     * @param raining       whether it is raining
     * @param rainIntensity current rain intensity
     * @param windSpeed     current wind speed in kilometres per hour
     * @param temperature   current temperature in degrees Celsius
     * @return localized world summary
     */
    static String worldReport(CommandBook book, Object worldName, int day, int month, int year,
                              int hour, int minute, double ageDays, boolean waterOn, boolean electricityOn,
                              boolean raining, float rainIntensity, float windSpeed, float temperature) {
        return book.text("world-info-report", worldName, day, month, year, formatClock(hour, minute),
                formatValue((float) ageDays), status(book, waterOn), status(book, electricityOn),
                yesNo(book, raining), formatValue(rainIntensity), formatValue(windSpeed),
                formatValue(temperature));
    }

    /**
     * Resolves a trusted on or off status fragment.
     *
     * @param book command book used for translations
     * @param on   state to translate
     * @return trusted localized status fragment
     */
    private static Object status(CommandBook book, boolean on) {
        return book.fragment(on ? "world-info-on" : "world-info-off");
    }

    /**
     * Sets the world clock to the configured daytime hour.
     *
     * @param book    command book used for translations, permissions and usage text
     * @param context execution context of the sender
     * @return localized success or rejection reply
     */
    private static String day(CommandBook book, CommandContext context) {
        if (context.length() > 0) {
            return book.text("world-day-usage", book.syntax("day"));
        }
        if (!book.allowed(context, PERMISSION_TIME_SET)) {
            return book.text("denied");
        }
        return setConfiguredHour(book, NODE_DAY_HOUR, DEFAULT_DAY_HOUR, "world-day-set");
    }

    /**
     * Sets the world clock to the configured nighttime hour.
     *
     * @param book    command book used for translations, permissions and usage text
     * @param context execution context of the sender
     * @return localized success or rejection reply
     */
    private static String night(CommandBook book, CommandContext context) {
        if (context.length() > 0) {
            return book.text("world-night-usage", book.syntax("night"));
        }
        if (!book.allowed(context, PERMISSION_TIME_SET)) {
            return book.text("denied");
        }
        return setConfiguredHour(book, NODE_NIGHT_HOUR, DEFAULT_NIGHT_HOUR, "world-night-set");
    }

    /**
     * Applies a configured hour to the current world date.
     *
     * @param book       command book used for translations and configuration
     * @param key        hour setting under the {@code world} section
     * @param fallback   hour used when the setting is absent or invalid
     * @param successKey message key reported after a successful change
     * @return localized success or rejection reply
     */
    private static String setConfiguredHour(CommandBook book, String key, int fallback, String successKey) {
        int hour = configuredHour(book, key, fallback);
        return applyTime(book, LocalTime.of(hour, 0), successKey);
    }

    /**
     * Parses a strict 24-hour clock value with two-digit hour and minute fields.
     *
     * @param value raw command argument
     * @return parsed time of day, or empty when the value is not a valid {@code HH:mm} clock
     */
    static Optional<LocalTime> parseClock(String value) {
        if (value == null) {
            return Optional.empty();
        }
        Matcher matcher = CLOCK_PATTERN.matcher(value.strip());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        int hour = Integer.parseInt(matcher.group(1));
        int minute = Integer.parseInt(matcher.group(2));
        return Optional.of(LocalTime.of(hour, minute));
    }

    /**
     * Triggers thunder and rumble at the position of the requested player.
     *
     * @param book    command book used for translations and usage text
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private static String thunder(CommandBook book, CommandContext context) {
        if (context.length() > 1) {
            return book.text("world-thunder-usage", book.syntax("thunder"));
        }
        IsoPlayer target;
        if (context.length() == 0) {
            target = context.player();
            if (target == null) {
                return book.text("world-thunder-console");
            }
        } else {
            String username = context.getString(0, "");
            target = Accounts.online(username).orElse(null);
            if (target == null) {
                return book.text("not-found", username);
            }
        }
        ClimateManager climate = ClimateManager.getInstance();
        if (climate == null) {
            return book.text("failed");
        }
        climate.transmitServerTriggerLightning(
                PZMath.fastfloor(target.getX()), PZMath.fastfloor(target.getY()), false, false, true);
        return book.text("world-thunder-done", target.getUsername());
    }

    /**
     * Resolves the localized yes or no word for a boolean state.
     *
     * @param book  command book used for translations
     * @param value state to translate
     * @return localized yes or no word
     */
    private static Object yesNo(CommandBook book, boolean value) {
        return book.fragment(value ? "world-yes" : "world-no");
    }

    /**
     * Formats a clock value as two-digit hour and minute fields.
     *
     * @param hour   hour in the range {@code 0-23}
     * @param minute minute in the range {@code 0-59}
     * @return clock text in {@code HH:mm} form
     */
    private static String formatClock(int hour, int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }

    /**
     * Formats a floating point world value with a single decimal digit.
     *
     * @param value measured world value
     * @return locale-independent decimal text
     */
    private static String formatValue(float value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * Inclusive world chunk bounds used by the chunk report.
     *
     * @param chunkX   world chunk coordinate on the X axis
     * @param chunkY   world chunk coordinate on the Y axis
     * @param minTileX first tile of the chunk on the X axis
     * @param maxTileX last tile of the chunk on the X axis
     * @param minTileY first tile of the chunk on the Y axis
     * @param maxTileY last tile of the chunk on the Y axis
     */
    record ChunkBounds(int chunkX, int chunkY, int minTileX, int maxTileX, int minTileY, int maxTileY) {
    }

    /**
     * Counts of the loaded contents of one chunk.
     *
     * @param players number of real players on the chunk squares
     * @param zombies number of zombies on the chunk squares
     * @param corpses number of corpses on the chunk squares
     * @param items   number of loose floor items on the chunk squares
     */
    private record Counts(int players, int zombies, int corpses, int items) {
    }
}
