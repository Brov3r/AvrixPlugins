package io.github.brov3r.survivex.vehicle;

import com.avrix.api.commands.CommandContext;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.VehicleScript;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;

/**
 * Registers the {@code /vehicle} command that lists, inspects, spawns and manages loaded vehicles.
 * <p>
 * The command uses the persistent SQL identifier of a vehicle rather than the transient runtime id.
 * Only vehicles that are present in the current world cell, added to the world, not removed from it
 * and registered on their chunk are considered loaded. Actions that change a vehicle additionally
 * require the matching {@code survivex.vehicle.<action>} permission; console senders are always
 * allowed by those checks. {@code list} and {@code models} show five entries per page.
 */
public final class VehicleCommands {

    private static final String COMMAND = "vehicle";
    private static final String PERMISSION = "survivex.vehicle";
    private static final String ACTION_PERMISSION_PREFIX = "survivex.vehicle.";
    private static final String USAGE = "/vehicle list [page] | models [search] [page] "
            + "| spawn <model> [player] | info|repair|refuel|flip [id] | remove <id>";
    private static final int PAGE_SIZE = 5;
    private static final int NEARBY_TILES = 5;
    private static final int NO_COOLDOWN = 0;

    /**
     * Prevents instantiation of the static registration entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private VehicleCommands() {
        throw new UnsupportedOperationException("This is an entrypoint class and cannot be instantiated.");
    }

    /**
     * Registers the {@code /vehicle} command and its messages.
     * <p>
     * The command requires {@code survivex.vehicle}. Spawning requires {@code survivex.vehicle.spawn},
     * and repair, refuel, flip and remove require their matching node. Console senders pass those
     * action checks. No aliases are registered and no cooldown is applied.
     *
     * @param book command book that owns registration, configuration and translations
     * @throws NullPointerException if {@code book} is null
     */
    public static void register(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        VehicleActions.messages(book);
        book.messages(messages());
        book.add(COMMAND, "veh", USAGE, PERMISSION, NO_COOLDOWN,
                context -> execute(book, context));
    }

    private static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("vehicle-world-unavailable", "The world is not loaded yet.");
        defaults.put("vehicle-list-header", "Loaded vehicles ({0}): page {1}/{2}.");
        defaults.put("vehicle-list-entry", "{0}, {1}, {2}, {3}, {4}");
        defaults.put("vehicle-list-empty", "No loaded vehicles were found.");
        defaults.put("vehicle-models-header", "Vehicle models ({0}): page {1}/{2}.");
        defaults.put("vehicle-models-entry", "{0}");
        defaults.put("vehicle-models-empty", "No vehicle models were found.");
        defaults.put("vehicle-models-none", "No vehicle models match \"{0}\".");
        defaults.put("vehicle-page-missing", "Page {0} does not exist; {1} page(s) are available.");
        defaults.put("vehicle-invalid-id", "Vehicle ID must be a positive decimal number.");
        defaults.put("vehicle-not-found", "No loaded vehicle has ID {0}.");
        defaults.put("vehicle-console-id",
                "Pass a vehicle ID when running this command from the console.");
        defaults.put("vehicle-none-nearby",
                "You are not in a vehicle and no vehicle is within {0} tiles on this floor.");
        defaults.put("vehicle-current-unavailable",
                "Your current vehicle is not available as a loaded vehicle.");
        defaults.put("vehicle-spawn-console",
                "Pass a player name when running this command from the console.");
        defaults.put("vehicle-model-missing", "Vehicle model \"{0}\" was not found.");
        defaults.put("vehicle-model-ambiguous", "Vehicle model \"{0}\" is ambiguous: {1}");
        defaults.put("vehicle-unknown", "unknown");
        defaults.put("vehicle-state-running", "running");
        defaults.put("vehicle-state-stopped", "stopped");
        defaults.put("vehicle-info-unavailable", "n/a");
        defaults.put("vehicle-info-percent", "{0}%");
        defaults.put("vehicle-info-no-driver", "none");
        defaults.put("vehicle-info-header", "Vehicle {0}: {1}");
        defaults.put("vehicle-info-position", "Position: {0}, {1}, {2} (floor {3})");
        defaults.put("vehicle-info-engine", "Engine: {0}, condition {1}%, fuel {2}, battery {3}");
        defaults.put("vehicle-info-occupancy", "Occupancy: {0}/{1}, driver: {2}");
        return defaults;
    }

    private static String execute(CommandBook book, CommandContext context) {
        String[] args = context.args();
        if (args.length == 0) {
            return vehicleAction(book, context, args, false, null, VehicleCommands::infoText);
        }
        String action = strip(args[0]).toLowerCase(Locale.ROOT);
        String[] rest = tail(args);
        return switch (action) {
            case "list" -> list(book, rest);
            case "models" -> models(book, rest);
            case "spawn" -> spawn(book, context, rest);
            case "info" -> vehicleAction(book, context, rest, false, null, VehicleCommands::infoText);
            case "repair" -> vehicleAction(book, context, rest, false, "repair",
                    (targetBook, loaded) -> VehicleActions.repair(targetBook, loaded.vehicle()));
            case "refuel" -> vehicleAction(book, context, rest, false, "refuel",
                    (targetBook, loaded) -> VehicleActions.refuel(targetBook, loaded.vehicle()));
            case "flip" -> vehicleAction(book, context, rest, false, "flip",
                    (targetBook, loaded) -> VehicleActions.flip(targetBook, loaded.vehicle()));
            case "remove" -> vehicleAction(book, context, rest, true, "remove",
                    (targetBook, loaded) -> VehicleActions.remove(targetBook, loaded.vehicle()));
            default -> usage(book);
        };
    }

    private static String list(CommandBook book, String[] args) {
        OptionalInt page = parseListPage(args);
        if (page.isEmpty()) {
            return usage(book);
        }
        if (!worldAvailable()) {
            return book.text("vehicle-world-unavailable");
        }
        Map<Integer, Loaded> loaded = loadedVehicles();
        int pages = pageCount(loaded.size());
        if (page.getAsInt() > pages) {
            return book.text("vehicle-page-missing", page.getAsInt(), pages);
        }
        if (loaded.isEmpty()) {
            return book.text("vehicle-list-empty");
        }

        StringBuilder reply = new StringBuilder(
                book.text("vehicle-list-header", loaded.size(), page.getAsInt(), pages));
        for (Loaded entry : pageItems(List.copyOf(loaded.values()), page.getAsInt())) {
            IsoGridSquare square = entry.square();
            reply.append('\n').append(book.text("vehicle-list-entry", entry.id(),
                    modelName(book, entry.vehicle()), square.getX(), square.getY(), square.getZ()));
        }
        return reply.toString();
    }

    private static String models(CommandBook book, String[] args) {
        Optional<ModelsRequest> request = parseModelsRequest(args);
        if (request.isEmpty()) {
            return usage(book);
        }
        ModelsRequest query = request.get();
        List<String> names = filterModels(modelNames(), query.search());
        int pages = pageCount(names.size());
        if (query.page() > pages) {
            return book.text("vehicle-page-missing", query.page(), pages);
        }
        if (names.isEmpty()) {
            return query.search().isEmpty()
                    ? book.text("vehicle-models-empty")
                    : book.text("vehicle-models-none", query.search());
        }

        StringBuilder reply = new StringBuilder(
                book.text("vehicle-models-header", names.size(), query.page(), pages));
        for (String name : pageItems(names, query.page())) {
            reply.append('\n').append(book.text("vehicle-models-entry", name));
        }
        return reply.toString();
    }

    private static String spawn(CommandBook book, CommandContext context, String[] args) {
        if (args.length == 0 || args.length > 2) {
            return usage(book);
        }
        String query = strip(args[0]);
        if (query.isEmpty() || (args.length == 2 && strip(args[1]).isEmpty())) {
            return usage(book);
        }
        if (!book.allowed(context, ACTION_PERMISSION_PREFIX + "spawn")) {
            return book.text("denied");
        }

        List<VehicleScript> scripts = allScripts();
        ModelMatch match = matchModel(query, namesOf(scripts));
        if (!match.found()) {
            return match.ambiguous()
                    ? book.text("vehicle-model-ambiguous", query, String.join(", ", match.candidates()))
                    : book.text("vehicle-model-missing", query);
        }
        VehicleScript model = findScript(scripts, match.name());
        if (model == null) {
            return book.text("vehicle-model-missing", query);
        }

        IsoPlayer target;
        if (args.length == 2) {
            String username = strip(args[1]);
            target = Accounts.online(username).orElse(null);
            if (target == null) {
                return book.text("not-found", username);
            }
        } else {
            target = context.player();
            if (target == null) {
                return book.text("vehicle-spawn-console");
            }
        }
        return VehicleActions.spawn(book, model, target);
    }

    private static String vehicleAction(CommandBook book, CommandContext context, String[] args,
                                        boolean idRequired, String permissionAction,
                                        VehicleOperation operation) {
        if (idRequired ? args.length != 1 : args.length > 1) {
            return usage(book);
        }
        Integer id = null;
        if (args.length == 1) {
            OptionalInt parsed = parseId(args[0]);
            if (parsed.isEmpty()) {
                return book.text("vehicle-invalid-id");
            }
            id = parsed.getAsInt();
        }
        if (permissionAction != null
                && !book.allowed(context, ACTION_PERMISSION_PREFIX + permissionAction)) {
            return book.text("denied");
        }

        VehicleResult result = resolveVehicle(book, context, id);
        if (result.error() != null) {
            return result.error();
        }
        return operation.apply(book, result.vehicle());
    }

    private static String infoText(CommandBook book, Loaded loaded) {
        BaseVehicle vehicle = loaded.vehicle();
        IsoGridSquare square = loaded.square();
        StringBuilder reply = new StringBuilder(
                book.text("vehicle-info-header", loaded.id(), modelName(book, vehicle)));
        reply.append('\n').append(book.text("vehicle-info-position",
                square.getX(), square.getY(), square.getZ(), square.getZ()));
        reply.append('\n').append(book.text("vehicle-info-engine",
                book.fragment(vehicle.isEngineRunning() ? "vehicle-state-running" : "vehicle-state-stopped"),
                vehicle.getEngineCondition(), fuel(book, vehicle), battery(book, vehicle)));
        reply.append('\n').append(book.text("vehicle-info-occupancy",
                occupiedSeats(vehicle), vehicle.getMaxPassengers(), driverName(book, vehicle)));
        return reply.toString();
    }

    private static VehicleResult resolveVehicle(CommandBook book, CommandContext context, Integer id) {
        if (!worldAvailable()) {
            return VehicleResult.error(book.text("vehicle-world-unavailable"));
        }
        Map<Integer, Loaded> loaded = loadedVehicles();
        if (id != null) {
            Loaded entry = loaded.get(id);
            return entry != null
                    ? VehicleResult.found(entry)
                    : VehicleResult.error(book.text("vehicle-not-found", id));
        }

        IsoPlayer player = context.player();
        if (player == null) {
            return VehicleResult.error(book.text("vehicle-console-id"));
        }
        BaseVehicle current = player.getVehicle();
        if (current != null) {
            Loaded entry = loaded.get(current.getSqlId());
            if (entry != null && entry.vehicle() == current) {
                return VehicleResult.found(entry);
            }
            return VehicleResult.error(book.text("vehicle-current-unavailable"));
        }

        OptionalInt nearest = nearestVehicleId(loaded.values(), player);
        if (nearest.isPresent()) {
            Loaded entry = loaded.get(nearest.getAsInt());
            if (entry != null) {
                return VehicleResult.found(entry);
            }
        }
        return VehicleResult.error(book.text("vehicle-none-nearby", NEARBY_TILES));
    }

    private static Map<Integer, Loaded> loadedVehicles() {
        Map<Integer, Loaded> result = new TreeMap<>();
        if (!worldAvailable()) {
            return result;
        }
        Set<Integer> ambiguous = new HashSet<>();
        for (BaseVehicle vehicle : IsoWorld.instance.currentCell.getVehicles()) {
            if (vehicle == null || !vehicle.addedToWorld || vehicle.isRemovedFromWorld()) {
                continue;
            }
            int id = vehicle.getSqlId();
            if (id <= 0 || ambiguous.contains(id)) {
                continue;
            }
            IsoGridSquare square = squareOf(vehicle);
            if (square == null) {
                continue;
            }
            IsoChunk chunk = square.getChunk();
            if (chunk == null || !chunk.loaded || !chunk.vehicles.contains(vehicle)) {
                continue;
            }
            Loaded loaded = new Loaded(vehicle, square, id);
            Loaded existing = result.putIfAbsent(id, loaded);
            if (existing != null && existing.vehicle() != vehicle) {
                result.remove(id);
                ambiguous.add(id);
            }
        }
        return result;
    }

    private static IsoGridSquare squareOf(BaseVehicle vehicle) {
        IsoGridSquare square = vehicle.getSquare();
        return square != null ? square : vehicle.getCurrentSquare();
    }

    private static boolean worldAvailable() {
        return IsoWorld.instance != null && IsoWorld.instance.currentCell != null;
    }

    private static OptionalInt nearestVehicleId(Collection<Loaded> loaded, IsoPlayer player) {
        List<VehiclePoint> points = new ArrayList<>(loaded.size());
        for (Loaded entry : loaded) {
            IsoGridSquare square = entry.square();
            points.add(new VehiclePoint(entry.id(), square.getX(), square.getY(), square.getZ()));
        }
        return selectNearest(points, floor(player.getX()), floor(player.getY()), floor(player.getZ()),
                NEARBY_TILES);
    }

    private static int floor(float value) {
        return (int) Math.floor(value);
    }

    private static int occupiedSeats(BaseVehicle vehicle) {
        int occupied = 0;
        for (int seat = 0; seat < vehicle.getMaxPassengers(); seat++) {
            if (vehicle.getCharacter(seat) != null) {
                occupied++;
            }
        }
        return occupied;
    }

    private static Object modelName(CommandBook book, BaseVehicle vehicle) {
        VehicleScript script = vehicle.getScript();
        String name = script == null ? null : script.getFullName();
        return name == null || name.isBlank() ? book.fragment("vehicle-unknown") : name;
    }

    private static Object fuel(CommandBook book, BaseVehicle vehicle) {
        VehiclePart tank = vehicle.getGasTank();
        if (tank == null || tank.isInventoryItemUninstalled() || tank.getContainerCapacity() <= 0) {
            return book.fragment("vehicle-info-unavailable");
        }
        float ratio = tank.getContainerContentAmount() / tank.getContainerCapacity();
        return percent(book, ratio);
    }

    private static Object battery(CommandBook book, BaseVehicle vehicle) {
        return percent(book, vehicle.getBatteryCharge());
    }

    private static Object percent(CommandBook book, float ratio) {
        int value = Math.round(Math.max(0.0f, Math.min(1.0f, ratio)) * 100.0f);
        return book.text("vehicle-info-percent", value);
    }

    private static Object driverName(CommandBook book, BaseVehicle vehicle) {
        IsoGameCharacter driver = vehicle.getDriver();
        if (driver == null) {
            return book.fragment("vehicle-info-no-driver");
        }
        if (driver instanceof IsoPlayer player) {
            String username = player.getUsername();
            if (username != null && !username.isBlank()) {
                return username;
            }
        }
        return book.fragment("vehicle-unknown");
    }

    private static List<VehicleScript> allScripts() {
        ScriptManager manager = ScriptManager.instance;
        if (manager == null) {
            return List.of();
        }
        List<VehicleScript> scripts = manager.getAllVehicleScripts();
        if (scripts == null) {
            return List.of();
        }
        List<VehicleScript> result = new ArrayList<>(scripts.size());
        for (VehicleScript script : scripts) {
            if (script != null) {
                result.add(script);
            }
        }
        return result;
    }

    private static List<String> modelNames() {
        return namesOf(allScripts());
    }

    private static List<String> namesOf(Collection<VehicleScript> scripts) {
        List<String> names = new ArrayList<>(scripts.size());
        for (VehicleScript script : scripts) {
            String name = script.getFullName();
            if (name != null && !name.isBlank()) {
                names.add(name);
            }
        }
        return names;
    }

    private static VehicleScript findScript(Collection<VehicleScript> scripts, String fullName) {
        for (VehicleScript script : scripts) {
            if (fullName.equals(script.getFullName())) {
                return script;
            }
        }
        return null;
    }

    private static String usage(CommandBook book) {
        return book.usage(COMMAND);
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    private static String[] tail(String[] args) {
        if (args.length <= 1) {
            return new String[0];
        }
        String[] rest = new String[args.length - 1];
        System.arraycopy(args, 1, rest, 0, rest.length);
        return rest;
    }

    /**
     * Parses the optional page argument of {@code /vehicle list}.
     *
     * @param args arguments after the {@code list} action
     * @return page number starting at one, or empty when the arguments are invalid
     */
    static OptionalInt parseListPage(String[] args) {
        if (args.length == 0) {
            return OptionalInt.of(1);
        }
        return args.length == 1 ? parsePage(args[0]) : OptionalInt.empty();
    }

    /**
     * Parses the arguments of {@code /vehicle models}.
     * <p>
     * A single numeric argument is a page number; any other single argument is a search filter.
     * With two arguments the first one is the search filter and the second one must be a page.
     *
     * @param args arguments after the {@code models} action
     * @return parsed search filter and page, or empty when the arguments are invalid
     */
    static Optional<ModelsRequest> parseModelsRequest(String[] args) {
        if (args.length == 0) {
            return Optional.of(new ModelsRequest("", 1));
        }
        if (args.length == 1) {
            String token = strip(args[0]);
            OptionalInt page = parsePage(token);
            if (page.isPresent()) {
                return Optional.of(new ModelsRequest("", page.getAsInt()));
            }
            return isDecimal(token)
                    ? Optional.empty()
                    : Optional.of(new ModelsRequest(token, 1));
        }
        if (args.length == 2) {
            OptionalInt page = parsePage(args[1]);
            return page.isPresent()
                    ? Optional.of(new ModelsRequest(strip(args[0]), page.getAsInt()))
                    : Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * Parses a positive decimal page number.
     *
     * @param value raw page argument
     * @return page number starting at one, or empty for a non-numeric, zero or negative value
     */
    static OptionalInt parsePage(String value) {
        return parsePositiveInt(value);
    }

    /**
     * Parses a positive decimal vehicle identifier.
     *
     * @param value raw identifier argument
     * @return positive identifier, or empty for a non-numeric, zero or negative value
     */
    static OptionalInt parseId(String value) {
        return parsePositiveInt(value);
    }

    private static OptionalInt parsePositiveInt(String value) {
        if (value == null) {
            return OptionalInt.empty();
        }
        String text = value.strip();
        if (!isDecimal(text)) {
            return OptionalInt.empty();
        }
        try {
            int number = Integer.parseInt(text);
            return number > 0 ? OptionalInt.of(number) : OptionalInt.empty();
        } catch (NumberFormatException ex) {
            return OptionalInt.empty();
        }
    }

    private static boolean isDecimal(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Filters and sorts vehicle model full names.
     * <p>
     * The filter is a case-insensitive substring of the full name, so it also matches model names
     * supplied by mods. The result contains unique names sorted case-insensitively.
     *
     * @param fullNames model full names to filter
     * @param search    case-insensitive substring, or blank to keep every name
     * @return immutable filtered and sorted names
     */
    static List<String> filterModels(Collection<String> fullNames, String search) {
        String needle = strip(search).toLowerCase(Locale.ROOT);
        return fullNames.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .distinct()
                .filter(name -> needle.isEmpty() || name.toLowerCase(Locale.ROOT).contains(needle))
                .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()))
                .toList();
    }

    /**
     * Resolves a model argument against known full names.
     * <p>
     * A full name with the same case wins. Otherwise a unique case-insensitive full name match is
     * used, and several such matches are reported as ambiguous. Without a full name match, the
     * argument must match the model name after the first module dot of exactly one model.
     *
     * @param query     model argument supplied by the sender
     * @param fullNames known model full names
     * @return resolved full name or the ambiguous candidates; an empty result means not found
     */
    static ModelMatch matchModel(String query, Collection<String> fullNames) {
        List<String> names = filterModels(fullNames, "");
        String needle = strip(query);
        if (needle.isEmpty()) {
            return ModelMatch.notFound();
        }
        for (String name : names) {
            if (name.equals(needle)) {
                return ModelMatch.found(name);
            }
        }
        List<String> fullMatches = new ArrayList<>();
        for (String name : names) {
            if (name.equalsIgnoreCase(needle)) {
                fullMatches.add(name);
            }
        }
        if (!fullMatches.isEmpty()) {
            return fullMatches.size() == 1
                    ? ModelMatch.found(fullMatches.get(0))
                    : ModelMatch.ambiguous(fullMatches);
        }
        List<String> shortMatches = new ArrayList<>();
        for (String name : names) {
            if (shortName(name).equalsIgnoreCase(needle)) {
                shortMatches.add(name);
            }
        }
        return shortMatches.size() == 1
                ? ModelMatch.found(shortMatches.get(0))
                : ModelMatch.ambiguous(shortMatches);
    }

    private static String shortName(String fullName) {
        int separator = fullName.indexOf('.');
        return separator < 0 ? fullName : fullName.substring(separator + 1);
    }

    /**
     * Selects the closest vehicle on the requested floor.
     * <p>
     * Tiles are compared by Euclidean distance on the map plane. Vehicles on another floor and
     * vehicles farther than the limit are ignored. Ties are resolved by the lower identifier so the
     * result is deterministic.
     *
     * @param points   candidate vehicles with tile coordinates
     * @param x        sender tile X coordinate
     * @param y        sender tile Y coordinate
     * @param z        sender floor
     * @param maxTiles maximum inclusive distance in tiles
     * @return identifier of the closest candidate, or empty when none is in range
     */
    static OptionalInt selectNearest(List<VehiclePoint> points, int x, int y, int z, int maxTiles) {
        if (maxTiles < 0) {
            return OptionalInt.empty();
        }
        long limit = (long) maxTiles * maxTiles;
        VehiclePoint best = null;
        long bestDistance = Long.MAX_VALUE;
        for (VehiclePoint point : points) {
            if (point.z() != z) {
                continue;
            }
            long dx = (long) point.x() - x;
            long dy = (long) point.y() - y;
            long distance = dx * dx + dy * dy;
            if (distance > limit) {
                continue;
            }
            boolean closer = distance < bestDistance
                    || (distance == bestDistance && point.id() < best.id());
            if (best == null || closer) {
                best = point;
                bestDistance = distance;
            }
        }
        return best == null ? OptionalInt.empty() : OptionalInt.of(best.id());
    }

    /**
     * Returns the number of pages needed for a result count.
     *
     * @param total number of result items
     * @return page count, at least one even for an empty result
     */
    static int pageCount(int total) {
        return Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    /**
     * Returns one page of result items.
     *
     * @param items result items
     * @param page  page number starting at one
     * @param <T>   item type
     * @return immutable slice of the requested page, empty when the page is past the end
     */
    static <T> List<T> pageItems(List<T> items, int page) {
        int from = (page - 1) * PAGE_SIZE;
        if (from < 0 || from >= items.size()) {
            return List.of();
        }
        return List.copyOf(items.subList(from, Math.min(from + PAGE_SIZE, items.size())));
    }

    /**
     * Vehicle loaded into the world together with its validated square.
     *
     * @param vehicle loaded vehicle
     * @param square  square that owns the vehicle
     * @param id      persistent SQL identifier
     */
    private record Loaded(BaseVehicle vehicle, IsoGridSquare square, int id) {
    }

    /**
     * Candidate vehicle position used by the nearest-vehicle selection.
     *
     * @param id persistent SQL identifier
     * @param x  tile X coordinate
     * @param y  tile Y coordinate
     * @param z  floor
     */
    record VehiclePoint(int id, int x, int y, int z) {
    }

    /**
     * Parsed filter and page of {@code /vehicle models}.
     *
     * @param search case-insensitive full-name substring, empty for no filter
     * @param page   page number starting at one
     */
    record ModelsRequest(String search, int page) {
    }

    /**
     * Result of resolving a model argument.
     *
     * @param name       matched full name, or {@code null} when not resolved
     * @param candidates ambiguous full names, empty when the model was found or not found at all
     */
    record ModelMatch(String name, List<String> candidates) {

        /**
         * Creates a resolved match.
         *
         * @param name matched full name
         * @return match holding the resolved full name
         */
        static ModelMatch found(String name) {
            return new ModelMatch(name, List.of());
        }

        /**
         * Creates an ambiguous match.
         *
         * @param candidates full names that share the requested short name
         * @return match holding every candidate
         */
        static ModelMatch ambiguous(List<String> candidates) {
            return new ModelMatch(null, List.copyOf(candidates));
        }

        /**
         * Creates an empty match.
         *
         * @return match without a name or candidates
         */
        static ModelMatch notFound() {
            return new ModelMatch(null, List.of());
        }

        /**
         * Returns whether a single model was resolved.
         *
         * @return {@code true} when the full name is available
         */
        boolean found() {
            return name != null;
        }

        /**
         * Returns whether several models share the requested short name.
         *
         * @return {@code true} when more than one candidate matched
         */
        boolean ambiguous() {
            return candidates.size() > 1;
        }
    }

    /**
     * Outcome of resolving the target vehicle of an action.
     *
     * @param vehicle resolved loaded vehicle, or {@code null} when resolution failed
     * @param error   reply to send when resolution failed, or {@code null} on success
     */
    private record VehicleResult(Loaded vehicle, String error) {

        static VehicleResult found(Loaded vehicle) {
            return new VehicleResult(vehicle, null);
        }

        static VehicleResult error(String message) {
            return new VehicleResult(null, message);
        }
    }

    /**
     * Operation applied to a resolved loaded vehicle.
     */
    @FunctionalInterface
    private interface VehicleOperation {

        /**
         * Applies the operation and builds the reply.
         *
         * @param book   command book used for translations
         * @param loaded resolved loaded vehicle
         * @return localized reply for the sender
         */
        String apply(CommandBook book, Loaded loaded);
    }
}
