package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandContext;
import io.github.brov3r.survivex.command.CommandBook;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.inventory.types.InventoryContainer;
import zombie.inventory.types.Moveable;
import zombie.iso.IsoGridSquare;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.network.ServerMap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Registers the commands that remove confirmed zombie corpses and loose ground items around a player.
 * <p>
 * Both commands work only on the floor of the sender and inside a strict tile circle. A single run
 * removes at most {@value #MAX_REMOVALS} objects so a large radius cannot stall the server tick.
 */
public final class CleanupCommands {

    /**
     * Mod data key that marks a dead body created from an ordinary zombie.
     * <p>
     * The key is written by the server mixin after the body copied the character mod data. A body
     * without the marker is never removed by the cleanup command, so old saves and player corpses
     * stay untouched.
     */
    public static final String ZOMBIE_CORPSE_MARKER = "SurviveXConfirmedZombieCorpse";

    private static final String PERMISSION_CORPSES = "survivex.corpses";
    private static final String PERMISSION_ITEMS = "survivex.cleanitems";
    private static final String USAGE_CORPSES = "corpses <radius>";
    private static final String USAGE_ITEMS = "cleanitems <radius>";
    private static final int MIN_RADIUS = 1;
    private static final int MAX_RADIUS = 50;
    private static final int MAX_REMOVALS = 500;

    /**
     * Prevents instantiation of the static registration entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private CleanupCommands() {
        throw new UnsupportedOperationException("This is an entrypoint class and cannot be instantiated.");
    }

    /**
     * Registers the corpse and ground item cleanup commands with their localized messages.
     * <p>
     * Both commands use no aliases, have no cooldown and are restricted by the configured
     * {@code survivex.corpses} and {@code survivex.cleanitems} permission nodes.
     *
     * @param book command book that owns registration, configuration and translations
     */
    public static void register(CommandBook book) {
        book.messages(messages());
        book.add("corpses", null, USAGE_CORPSES, PERMISSION_CORPSES, 0,
                context -> cleanup(book, context, true));
        book.add("cleanitems", null, USAGE_ITEMS, PERMISSION_ITEMS, 0,
                context -> cleanup(book, context, false));
    }

    /**
     * Builds the message defaults used by the cleanup commands.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("world-cleanup-corpses-done", "Removed {0} zombie corpse(s) within {1} tile(s).");
        defaults.put("world-cleanup-corpses-none", "No confirmed zombie corpses were found within {0} tile(s).");
        defaults.put("world-cleanup-corpses-limit",
                "Removed {0} zombie corpse(s); the limit of 500 was reached, run the command again to continue.");
        defaults.put("world-cleanup-items-done", "Removed {0} ground item(s) within {1} tile(s).");
        defaults.put("world-cleanup-items-none", "No loose ground items were found within {0} tile(s).");
        defaults.put("world-cleanup-items-limit",
                "Removed {0} ground item(s); the limit of 500 was reached, run the command again to continue.");
        defaults.put("world-cleanup-invalid-radius", "Pass a whole radius between 1 and 50 tiles.");
        defaults.put("world-cleanup-usage", "Usage: /{0}");
        return defaults;
    }

    /**
     * Removes corpses or ground items in the tile circle around the sender.
     *
     * @param book    command book used for translations and permissions
     * @param context execution context of the sender
     * @param corpses {@code true} to remove corpses, {@code false} to remove ground items
     * @return localized reply for the sender
     */
    private static String cleanup(CommandBook book, CommandContext context, boolean corpses) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        String command = corpses ? "corpses" : "cleanitems";
        if (context.length() != 1) {
            return book.text("world-cleanup-usage", book.syntax(command));
        }
        OptionalInt radius = parseRadius(context.getString(0, ""));
        if (radius.isEmpty()) {
            return book.text("world-cleanup-invalid-radius");
        }

        int centerX = PZMath.fastfloor(player.getX());
        int centerY = PZMath.fastfloor(player.getY());
        int floor = PZMath.fastfloor(player.getZ());
        int limit = radius.getAsInt();
        int removed = 0;
        for (int dx = -limit; dx <= limit && removed < MAX_REMOVALS; dx++) {
            for (int dy = -limit; dy <= limit && removed < MAX_REMOVALS; dy++) {
                if (!withinRadius(dx, dy, limit)) {
                    continue;
                }
                IsoGridSquare square = squareAt(centerX + dx, centerY + dy, floor);
                if (square == null) {
                    continue;
                }
                int remaining = MAX_REMOVALS - removed;
                removed += corpses ? cleanCorpses(square, remaining) : cleanItems(square, remaining);
            }
        }
        String prefix = corpses ? "world-cleanup-corpses" : "world-cleanup-items";
        return reply(book, removed, limit, prefix + "-done", prefix + "-none", prefix + "-limit");
    }

    /**
     * Removes confirmed zombie corpses from one square without exceeding the remaining limit.
     *
     * @param square    square whose corpses are removed
     * @param remaining maximum number of corpses that may still be removed in this run
     * @return number of removed corpses
     */
    private static int cleanCorpses(IsoGridSquare square, int remaining) {
        if (remaining <= 0 || square.getStaticMovingObjects().isEmpty()) {
            return 0;
        }
        int removed = 0;
        for (IsoDeadBody body : square.getDeadBodys()) {
            if (removed >= remaining) {
                break;
            }
            if (removableCorpse(body, square)) {
                square.removeCorpse(body, false);
                removed++;
            }
        }
        return removed;
    }

    /**
     * Removes loose ground items from one square without exceeding the remaining limit.
     *
     * @param square    square whose world items are removed
     * @param remaining maximum number of items that may still be removed in this run
     * @return number of items removed successfully
     */
    private static int cleanItems(IsoGridSquare square, int remaining) {
        if (remaining <= 0 || square.getWorldObjects().isEmpty()) {
            return 0;
        }
        int removed = 0;
        for (IsoWorldInventoryObject object : new ArrayList<>(square.getWorldObjects())) {
            if (removed >= remaining) {
                break;
            }
            if (removableGroundItem(object, square)
                    && square.transmitRemoveItemFromSquare(object, false) >= 0) {
                removed++;
            }
        }
        return removed;
    }

    /**
     * Checks whether a dead body is a confirmed ordinary zombie corpse that is safe to remove.
     * <p>
     * The body must carry the mod data marker written when it was created from a non-reanimated
     * zombie, must still be a zombie and must not be an animal, a player corpse, a fake-dead body,
     * a hooked body or a body that is currently grappled.
     *
     * @param body   candidate body from the square snapshot
     * @param square square that owns the body
     * @return {@code true} if the body can be removed safely
     */
    private static boolean removableCorpse(IsoDeadBody body, IsoGridSquare square) {
        if (body == null || body.getSquare() != square) {
            return false;
        }
        if (!body.isZombie() || body.isAnimal() || body.isPlayer() || !body.hasModData()) {
            return false;
        }
        Object marker = body.getModData().rawget(ZOMBIE_CORPSE_MARKER);
        if (!Boolean.TRUE.equals(marker)) {
            return false;
        }
        return !body.isFakeDead()
                && !body.isOnHook()
                && !body.isPerformingAnyGrappleAnimation()
                && !body.isBeingGrappled();
    }

    /**
     * Checks whether a world inventory object is a loose ground item that is safe to remove.
     * <p>
     * The object must still be attached to the expected square and its item, must not belong to a
     * container, must lie flat on the ground and must not be a container with contents, a movable
     * piece of furniture, a corpse or an animal item. Sandbox-protected, extended-placement and
     * liquid-carrying items are left in place.
     *
     * @param object candidate world inventory object from the square snapshot
     * @param square square that owns the object
     * @return {@code true} if the object can be removed safely
     */
    private static boolean removableGroundItem(IsoWorldInventoryObject object, IsoGridSquare square) {
        if (object == null || object.getSquare() != square) {
            return false;
        }
        if (object.isIgnoreRemoveSandbox() || object.isExtendedPlacement() || object.getOffZ() != 0.0f
                || object.getFluidAmount() > 0.0f) {
            return false;
        }
        InventoryItem item = object.getItem();
        if (item == null || item.getWorldItem() != object || item.getContainer() != null) {
            return false;
        }
        if (item instanceof InventoryContainer container && !container.isEmpty()) {
            return false;
        }
        if (item instanceof Moveable || item instanceof AnimalInventoryItem) {
            return false;
        }
        return !item.isHumanCorpse() && !item.isAnimalCorpse();
    }

    /**
     * Resolves a loaded square from the server map.
     *
     * @param x world tile x coordinate
     * @param y world tile y coordinate
     * @param z world floor level
     * @return loaded square, or {@code null} when the map is unavailable or the square is not loaded
     */
    private static IsoGridSquare squareAt(int x, int y, int z) {
        ServerMap map = ServerMap.instance;
        return map == null ? null : map.getGridSquare(x, y, z);
    }

    /**
     * Builds the localized completion reply for a cleanup run.
     *
     * @param book     command book used for translations
     * @param removed  number of removed objects
     * @param radius   radius used by the run
     * @param doneKey  message key for a completed run below the removal limit
     * @param noneKey  message key for a run that removed nothing
     * @param limitKey message key for a run that reached the removal limit
     * @return localized reply for the sender
     */
    private static String reply(CommandBook book, int removed, int radius, String doneKey, String noneKey,
                                String limitKey) {
        if (removed >= MAX_REMOVALS) {
            return book.text(limitKey, removed);
        }
        return removed == 0 ? book.text(noneKey, radius) : book.text(doneKey, removed, radius);
    }

    /**
     * Parses a strict whole-tile radius.
     *
     * @param value raw command argument
     * @return parsed radius between {@value #MIN_RADIUS} and {@value #MAX_RADIUS}, or empty when the
     *         value is not a whole number in that range
     */
    static OptionalInt parseRadius(String value) {
        if (value == null) {
            return OptionalInt.empty();
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty() || !trimmed.chars().allMatch(Character::isDigit)) {
            return OptionalInt.empty();
        }
        try {
            int radius = Integer.parseInt(trimmed);
            return radius >= MIN_RADIUS && radius <= MAX_RADIUS ? OptionalInt.of(radius) : OptionalInt.empty();
        } catch (NumberFormatException overflow) {
            return OptionalInt.empty();
        }
    }

    /**
     * Checks whether a tile offset lies inside the inclusive tile circle.
     *
     * @param dx     horizontal offset from the center tile
     * @param dy     vertical offset from the center tile
     * @param radius accepted circle radius
     * @return {@code true} when {@code dx * dx + dy * dy} does not exceed {@code radius * radius}
     */
    static boolean withinRadius(int dx, int dy, int radius) {
        return dx * dx + dy * dy <= radius * radius;
    }
}
