package io.github.brov3r.survivex.kit;

import com.avrix.api.commands.CommandContext;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.Item;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Registers and executes the administrative world kit commands.
 * <p>
 * {@code /createkit} snapshots the inventory of the calling player without removing any items,
 * {@code /delkit} hides a configured kit or removes a world kit, and {@code /resetkit} clears one
 * stored claim. Kit definition changes are written to the world database and applied to the
 * in-memory {@link KitCatalog} immediately.
 */
final class KitAdminCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(KitAdminCommands.class);

    private static final String CREATE = "createkit";
    private static final String DELETE = "delkit";
    private static final String RESET = "resetkit";
    private static final String CREATE_USAGE =
            "/createkit <name> [cooldown=SECONDS] [uses=COUNT] [permission=NODE]";
    private static final String DELETE_USAGE = "/delkit <name>";
    private static final String RESET_USAGE = "/resetkit <player> <name>";
    private static final int MAX_NAME_LENGTH = 32;
    private static final Options INVALID_OPTIONS = new Options(false, 0, 0, "");

    /**
     * Prevents instantiation of the command helper.
     *
     * @throws UnsupportedOperationException always
     */
    private KitAdminCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the world kit commands and writes their message defaults.
     *
     * @param book      command book that owns the commands and messages
     * @param claims    claim store used by {@code /resetkit}
     * @param worldKits persistent store for kits created at runtime
     * @param catalog   effective catalog updated by every successful change
     * @throws NullPointerException if any argument is {@code null}
     */
    static void register(CommandBook book, KitClaims claims, WorldKits worldKits,
                         KitCatalog catalog) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(claims, "Claim store cannot be null");
        Objects.requireNonNull(worldKits, "World kit store cannot be null");
        Objects.requireNonNull(catalog, "Kit catalog cannot be null");
        book.messages(messages());
        book.add(CREATE, "makekit,ck", CREATE_USAGE, "survivex.createkit", 0,
                context -> execute(CREATE, book, context,
                        () -> create(book, worldKits, catalog, context)));
        book.add(DELETE, "removekit,dk", DELETE_USAGE, "survivex.delkit", 0,
                context -> execute(DELETE, book, context,
                        () -> delete(book, worldKits, catalog, context)));
        book.add(RESET, "clearkituses,rk", RESET_USAGE, "survivex.resetkit", 0,
                context -> execute(RESET, book, context,
                        () -> reset(book, claims, context)));
    }

    private static String execute(String command, CommandBook book, CommandContext context,
                                  Supplier<String> action) {
        try {
            return action.get();
        } catch (RuntimeException ex) {
            LOGGER.warn("{} command failed for '{}'", command, context.senderName(), ex);
            return book.text("failed");
        }
    }

    private static String create(CommandBook book, WorldKits worldKits, KitCatalog catalog,
                                 CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        String[] args = context.args();
        if (args.length == 0) {
            return usage(book, CREATE);
        }
        String id = Kit.canonicalId(args[0]);
        if (!isValidName(id)) {
            return book.text("createkit-invalid-name", args[0]);
        }
        Options options = parseOptions(args);
        if (!options.valid()) {
            return usage(book, CREATE);
        }
        if (catalog.contains(id)) {
            return book.text("createkit-duplicate", id);
        }

        ItemContainer inventory = player.getInventory();
        if (inventory == null) {
            return book.text("failed");
        }
        Map<String, Integer> items = new TreeMap<>();
        int total = 0;
        for (InventoryItem item : inventory.getItems()) {
            if (item == null) {
                continue;
            }
            String type = item.getFullType();
            if (type == null || type.isBlank() || !type.contains(".")) {
                return book.text("createkit-invalid-item", type == null ? "" : type);
            }
            Item script = ScriptManager.instance.FindItem(type);
            if (script == null || script.getObsolete() || !type.equals(script.getFullName())) {
                return book.text("createkit-invalid-item", type);
            }
            int count = item.getCount();
            if (count < 1) {
                return book.text("createkit-invalid-item", type);
            }
            long merged = (long) items.getOrDefault(type, 0) + count;
            if (merged > Kit.MAX_ITEM_COUNT) {
                return book.text("createkit-item-limit", type, Kit.MAX_ITEM_COUNT);
            }
            long newTotal = (long) total + count;
            if (newTotal > Kit.MAX_ITEM_COUNT) {
                return book.text("createkit-total-limit", Kit.MAX_ITEM_COUNT);
            }
            items.put(type, (int) merged);
            total = (int) newTotal;
        }
        if (items.isEmpty()) {
            return book.text("createkit-empty");
        }

        Kit kit;
        try {
            kit = Kit.create(id, options.permission(), options.cooldownSeconds(), options.maxUses(),
                    items);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Could not build kit '{}' for '{}'", id, context.senderName(), ex);
            return book.text("failed");
        }
        worldKits.save(kit);
        catalog.put(kit);
        return book.text("createkit-created", kit.id(), items.size(), total);
    }

    private static String delete(CommandBook book, WorldKits worldKits, KitCatalog catalog,
                                 CommandContext context) {
        String[] args = context.args();
        if (args.length != 1) {
            return usage(book, DELETE);
        }
        String id = Kit.canonicalId(args[0]);
        if (id.isEmpty() || !catalog.contains(id)) {
            return book.text("kit-not-found", args[0]);
        }
        boolean configured = KitCommands.loadKits(book).containsKey(id);
        if (configured) {
            worldKits.disable(id);
        } else {
            worldKits.delete(id);
        }
        catalog.remove(id);
        return book.text(configured ? "delkit-disabled" : "delkit-removed", id);
    }

    private static String reset(CommandBook book, KitClaims claims, CommandContext context) {
        String[] args = context.args();
        if (args.length != 2) {
            return usage(book, RESET);
        }
        String playerName = args[0].strip();
        String id = Kit.canonicalId(args[1]);
        if (playerName.isEmpty() || id.isEmpty()) {
            return usage(book, RESET);
        }
        int cleared = claims.reset(playerName, id);
        return cleared > 0
                ? book.text("resetkit-cleared", cleared, id, playerName)
                : book.text("resetkit-none", id, playerName);
    }

    /**
     * Parses the optional {@code key=value} arguments of {@code /createkit}.
     *
     * @param args command arguments, where the first element is the kit name
     * @return parsed options, or {@link #INVALID_OPTIONS} for an unknown, repeated or malformed
     *         option
     * @throws NullPointerException if {@code args} is {@code null}
     */
    static Options parseOptions(String[] args) {
        Objects.requireNonNull(args, "Arguments cannot be null");
        int cooldownSeconds = 0;
        int maxUses = 0;
        String permission = "";
        Set<String> seen = new HashSet<>();
        for (int index = 1; index < args.length; index++) {
            String token = args[index].strip();
            int separator = token.indexOf('=');
            if (separator <= 0) {
                return INVALID_OPTIONS;
            }
            String key = token.substring(0, separator).strip().toLowerCase(Locale.ROOT);
            String value = token.substring(separator + 1).strip();
            if (!seen.add(key)) {
                return INVALID_OPTIONS;
            }
            switch (key) {
                case "cooldown" -> {
                    OptionalInt parsed = parseNonNegative(value);
                    if (parsed.isEmpty()) {
                        return INVALID_OPTIONS;
                    }
                    cooldownSeconds = parsed.getAsInt();
                }
                case "uses" -> {
                    OptionalInt parsed = parseNonNegative(value);
                    if (parsed.isEmpty()) {
                        return INVALID_OPTIONS;
                    }
                    maxUses = parsed.getAsInt();
                }
                case "permission" -> {
                    if (containsWhitespace(value)) {
                        return INVALID_OPTIONS;
                    }
                    permission = value;
                }
                default -> {
                    return INVALID_OPTIONS;
                }
            }
        }
        return new Options(true, cooldownSeconds, maxUses, permission);
    }

    /**
     * Checks whether a canonical kit name is safe to use as a world kit key.
     *
     * @param canonicalName kit name already normalized with {@link Kit#canonicalId(String)}
     * @return {@code true} for 1 to 32 lowercase letters, digits, underscores or dashes
     */
    static boolean isValidName(String canonicalName) {
        if (canonicalName == null || canonicalName.isEmpty()
                || canonicalName.length() > MAX_NAME_LENGTH) {
            return false;
        }
        for (int index = 0; index < canonicalName.length(); index++) {
            char character = canonicalName.charAt(index);
            boolean allowed = (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '_' || character == '-';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private static OptionalInt parseNonNegative(String value) {
        if (value.isEmpty()) {
            return OptionalInt.empty();
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return OptionalInt.empty();
            }
        }
        try {
            long parsed = Long.parseLong(value);
            if (parsed > Integer.MAX_VALUE) {
                return OptionalInt.empty();
            }
            return OptionalInt.of((int) parsed);
        } catch (NumberFormatException ex) {
            return OptionalInt.empty();
        }
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static String usage(CommandBook book, String command) {
        return book.text(command + "-usage", book.syntax(command));
    }

    private static Map<String, String> messages() {
        return Map.ofEntries(
                Map.entry("createkit-usage", "Usage: {0}"),
                Map.entry("createkit-created", "Created kit {0} with {1} item type(s) and {2} item(s)."),
                Map.entry("createkit-duplicate", "Kit {0} already exists."),
                Map.entry("createkit-invalid-name",
                        "Invalid kit name '{0}'. Use 1-32 lowercase letters, digits, underscores or dashes."),
                Map.entry("createkit-invalid-item", "Inventory item '{0}' cannot be used in a kit."),
                Map.entry("createkit-item-limit",
                        "Kit item {0} exceeds the {1}-unit limit for one item type."),
                Map.entry("createkit-total-limit",
                        "The kit would exceed the {0}-item limit. Remove items first."),
                Map.entry("createkit-empty", "Your inventory has no items to build a kit from."),
                Map.entry("delkit-usage", "Usage: {0}"),
                Map.entry("delkit-removed", "Deleted kit {0}."),
                Map.entry("delkit-disabled", "Disabled kit {0} for this world."),
                Map.entry("resetkit-usage", "Usage: {0}"),
                Map.entry("resetkit-cleared", "Cleared {0} use record(s) of kit {1} for {2}."),
                Map.entry("resetkit-none", "No use record of kit {0} was found for {1}.")
        );
    }

    /**
     * Parsed {@code /createkit} options.
     *
     * @param valid           whether every option was recognized and well formed
     * @param cooldownSeconds cooldown between claims in seconds
     * @param maxUses         maximum claims per player, or {@code 0} for unlimited use
     * @param permission      permission node, or an empty string for a public kit
     */
    record Options(boolean valid, int cooldownSeconds, int maxUses, String permission) {
    }
}
