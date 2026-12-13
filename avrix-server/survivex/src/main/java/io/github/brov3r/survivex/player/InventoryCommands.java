package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.utils.ItemUtils;
import io.github.brov3r.survivex.command.CommandBook;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Registers inventory administration commands on the SurviveX command book.
 * <p>
 * Each command requires its own {@code survivex.<name>} permission. Optional targets resolve exact
 * online usernames; console senders must name a target, and an unknown name is never replaced by the
 * sender. Clearing requires exactly one nonblank explicit username, including when the sender clears
 * their own inventory; there is no confirmation token and no implicit self target. Item quantities are
 * capped by both {@code inventory.max-count} and the item-spawn limit.
 */
public final class InventoryCommands {
    private static final String ITEM = "item";
    private static final String CLEAR_INVENTORY = "clearinventory";
    private static final String REPAIR = "repair";

    private static final String ITEM_USAGE = "/item <fullType> [count] [player]";
    private static final String CLEAR_INVENTORY_USAGE = "/clearinventory <player>";
    private static final String REPAIR_USAGE = "/repair [hand|all] [player]";

    private static final String PERMISSION_ITEM = "survivex.item";
    private static final String PERMISSION_CLEAR_INVENTORY = "survivex.clearinventory";
    private static final String PERMISSION_REPAIR = "survivex.repair";

    private static final int DEFAULT_MAX_COUNT = 100;
    // ItemUtils inserts at most this many items in a single call.
    private static final int VIRTUAL_MAX_COUNT = 100;
    private static final int NO_COOLDOWN = 0;
    private static final String SCOPE_HAND = "hand";
    private static final String SCOPE_ALL = "all";
    private static final String UNKNOWN_PLAYER = "UnknownPlayer";

    private InventoryCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the item, clear-inventory and repair commands.
     *
     * @param book command book that receives message defaults and command handlers
     */
    public static void register(CommandBook book) {
        CommentedConfigurationNode maxCountNode = book.root().node("inventory", "max-count");
        if (maxCountNode.virtual()) {
            maxCountNode.raw(DEFAULT_MAX_COUNT);
        }

        book.messages(messages());

        book.add(ITEM, "give,i", ITEM_USAGE, PERMISSION_ITEM, NO_COOLDOWN,
                context -> give(book, context));
        book.add(CLEAR_INVENTORY, "ci,clearinv", CLEAR_INVENTORY_USAGE, PERMISSION_CLEAR_INVENTORY,
                NO_COOLDOWN, context -> clearInventory(book, context));
        book.add(REPAIR, "fix", REPAIR_USAGE, PERMISSION_REPAIR, NO_COOLDOWN,
                context -> repair(book, context));
    }

    private static Map<String, String> messages() {
        return Map.ofEntries(
                Map.entry("inventory-item-success", "Gave {0} x{1} to {2}."),
                Map.entry("inventory-item-invalid-type", "Unknown item type: {0}."),
                Map.entry("inventory-item-invalid-count",
                        "Quantity must be a whole number between 1 and {0}."),
                Map.entry("inventory-target-required",
                        "Specify the target player name when running from the console."),
                Map.entry("inventory-clear-success", "Removed {0} item(s) from {1}."),
                Map.entry("inventory-clear-empty", "No items were removed from {0}."),
                Map.entry("inventory-repair-success", "Repaired {0} item(s) for {1}."),
                Map.entry("inventory-repair-none", "No damaged items to repair for {0}.")
        );
    }

    private static String give(CommandBook book, CommandContext context) {
        if (context.length() < 1 || context.length() > 3) {
            return book.usage(ITEM);
        }

        String type = context.getString(0, "").strip();
        if (!isFullType(type)) {
            return book.text("inventory-item-invalid-type", type);
        }

        int maxCount = maxCount(book);
        OptionalInt quantity = parseQuantity(context.getString(1, "1"), maxCount);
        if (quantity.isEmpty()) {
            return book.text("inventory-item-invalid-count", maxCount);
        }

        String targetName = "";
        if (context.length() == 3) {
            targetName = context.getString(2, "").strip();
            if (targetName.isEmpty()) {
                return book.usage(ITEM);
            }
        }

        Target target = resolveTarget(book, context, targetName);
        if (target.error() != null) {
            return target.error();
        }

        List<InventoryItem> added = ItemUtils.addItem(target.player(), type, quantity.getAsInt());
        if (added.isEmpty()) {
            return ItemUtils.create(type) == null
                    ? book.text("inventory-item-invalid-type", type)
                    : book.text("failed");
        }
        return book.text("inventory-item-success", type, added.size(), playerName(target.player()));
    }

    private static String clearInventory(CommandBook book, CommandContext context) {
        ClearArguments arguments = parseClear(context);
        if (!arguments.valid()) {
            return book.usage(CLEAR_INVENTORY);
        }

        Target target = resolveTarget(book, context, arguments.target());
        if (target.error() != null) {
            return target.error();
        }
        String name = playerName(target.player());
        Set<String> types = new LinkedHashSet<>();
        for (InventoryItem item : target.player().getInventory().getItems()) {
            if (item == null) {
                continue;
            }
            String type = item.getFullType();
            if (type != null && !type.isBlank()) {
                types.add(type);
            }
        }

        int removed = 0;
        for (String type : types) {
            removed += ItemUtils.removeItem(target.player(), type, 0);
        }
        return removed == 0
                ? book.text("inventory-clear-empty", name)
                : book.text("inventory-clear-success", removed, name);
    }

    private static String repair(CommandBook book, CommandContext context) {
        RepairArguments arguments = parseRepair(context);
        if (!arguments.valid()) {
            return book.usage(REPAIR);
        }

        Target target = resolveTarget(book, context, arguments.target());
        if (target.error() != null) {
            return target.error();
        }

        List<InventoryItem> candidates = new ArrayList<>(2);
        if (SCOPE_ALL.equals(arguments.scope())) {
            candidates.addAll(target.player().getInventory().getItems());
        } else {
            candidates.add(target.player().getPrimaryHandItem());
            candidates.add(target.player().getSecondaryHandItem());
        }

        Set<InventoryItem> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        int repaired = 0;
        for (InventoryItem item : candidates) {
            if (item == null || !seen.add(item)) {
                continue;
            }

            boolean changed = false;
            int conditionMax = item.getConditionMax();
            if (conditionMax > 0 && item.getCondition() < conditionMax) {
                item.setConditionNoSound(conditionMax);
                changed = true;
            }
            if (item.hasHeadCondition() && item.getHeadCondition() < item.getHeadConditionMax()) {
                item.setHeadCondition(item.getHeadConditionMax());
                changed = true;
            }
            if (changed) {
                item.syncItemFields();
                repaired++;
            }
        }

        String name = playerName(target.player());
        return repaired == 0
                ? book.text("inventory-repair-none", name)
                : book.text("inventory-repair-success", repaired, name);
    }

    private static Target resolveTarget(CommandBook book, CommandContext context, String targetName) {
        if (targetName != null && !targetName.isBlank()) {
            IsoPlayer player = Accounts.online(targetName).orElse(null);
            return player == null
                    ? new Target(null, book.text("not-found", targetName))
                    : new Target(player, null);
        }

        IsoPlayer player = context.player();
        return player == null
                ? new Target(null, book.text("inventory-target-required"))
                : new Target(player, null);
    }

    private static String playerName(IsoPlayer player) {
        String username = player.getUsername();
        return username == null || username.isBlank() ? UNKNOWN_PLAYER : username;
    }

    private static int maxCount(CommandBook book) {
        CommentedConfigurationNode node = book.root().node("inventory", "max-count");
        return effectiveMaxCount(node.raw());
    }

    /**
     * Resolves the configured item limit and applies the item-spawn ceiling.
     *
     * @param rawValue raw configuration value, or {@code null} when the key is absent
     * @return positive item limit not greater than the virtual item-spawn maximum
     */
    static int effectiveMaxCount(Object rawValue) {
        int configured = DEFAULT_MAX_COUNT;
        if (rawValue instanceof Number number) {
            configured = number.intValue();
        } else if (rawValue instanceof CharSequence text) {
            try {
                configured = Integer.parseInt(text.toString().strip());
            } catch (NumberFormatException ignored) {
                configured = DEFAULT_MAX_COUNT;
            }
        }
        if (configured <= 0) {
            configured = DEFAULT_MAX_COUNT;
        }
        return Math.min(configured, VIRTUAL_MAX_COUNT);
    }

    /**
     * Parses a positive whole-number quantity and clamps it to the supplied limit.
     *
     * @param raw      raw argument text
     * @param maxCount inclusive upper bound
     * @return parsed quantity, or empty when the value is missing or malformed
     */
    static OptionalInt parseQuantity(String raw, int maxCount) {
        if (raw == null) {
            return OptionalInt.empty();
        }
        String value = raw.strip();
        if (value.isEmpty()) {
            return OptionalInt.empty();
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return OptionalInt.empty();
            }
        }

        long quantity;
        try {
            quantity = Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return OptionalInt.of(Math.max(1, maxCount));
        }
        if (quantity <= 0) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((int) Math.min(quantity, Math.max(1, maxCount)));
    }

    /**
     * Parses clear-inventory arguments as exactly one nonblank explicit username.
     * <p>
     * There is no confirmation token and no implicit self target. The literal {@code confirm} is treated
     * as an ordinary username when it occupies the only argument.
     *
     * @param context execution context holding the positional arguments
     * @return parsed arguments, with {@code valid} set to {@code false} when the name is missing,
     *         blank or accompanied by an extra argument
     */
    static ClearArguments parseClear(CommandContext context) {
        if (context.length() != 1) {
            return new ClearArguments(false, "");
        }

        String target = context.getString(0, "").strip();
        if (target.isEmpty()) {
            return new ClearArguments(false, "");
        }
        return new ClearArguments(true, target);
    }

    /**
     * Parses repair arguments as an optional scope followed by an optional target.
     *
     * @param context execution context holding the positional arguments
     * @return parsed arguments, with {@code valid} set to {@code false} for ambiguous input
     */
    static RepairArguments parseRepair(CommandContext context) {
        if (context.length() == 0) {
            return new RepairArguments(true, SCOPE_HAND, "");
        }
        if (context.length() > 2) {
            return new RepairArguments(false, SCOPE_HAND, "");
        }

        String first = context.getString(0, "").strip();
        if (isScope(first)) {
            String target = context.length() == 2 ? context.getString(1, "").strip() : "";
            if (context.length() == 2 && target.isEmpty()) {
                return new RepairArguments(false, SCOPE_HAND, "");
            }
            return new RepairArguments(true, first.toLowerCase(Locale.ROOT), target);
        }
        if (context.length() == 2 || first.isEmpty()) {
            return new RepairArguments(false, SCOPE_HAND, "");
        }
        return new RepairArguments(true, SCOPE_HAND, first);
    }

    /**
     * Checks whether the text is a namespaced full item type without whitespace.
     *
     * @param type candidate item type
     * @return {@code true} for values shaped like {@code Base.Axe}
     */
    static boolean isFullType(String type) {
        if (type == null || type.isBlank()) {
            return false;
        }
        int separator = type.indexOf('.');
        if (separator <= 0 || separator == type.length() - 1) {
            return false;
        }
        return type.chars().noneMatch(Character::isWhitespace);
    }

    private static boolean isScope(String value) {
        return SCOPE_HAND.equalsIgnoreCase(value) || SCOPE_ALL.equalsIgnoreCase(value);
    }

    /**
     * Parsed clear-inventory arguments.
     *
     * @param valid  whether the arguments contain exactly one nonblank username
     * @param target exact username supplied by the sender
     */
    record ClearArguments(boolean valid, String target) {
    }

    /**
     * Parsed repair arguments.
     *
     * @param valid  whether the arguments describe an unambiguous request
     * @param scope  repair scope, either {@code hand} or {@code all}
     * @param target requested player name, or an empty string for the sender
     */
    record RepairArguments(boolean valid, String scope, String target) {
    }

    private record Target(IsoPlayer player, String error) {
    }
}
