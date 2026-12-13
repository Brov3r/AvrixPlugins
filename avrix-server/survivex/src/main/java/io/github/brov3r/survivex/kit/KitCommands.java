package io.github.brov3r.survivex.kit;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.utils.ItemUtils;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.inventory.ItemContainer;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.Item;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Registers and executes the player-facing {@code /kit} command family and wires the effective
 * world kit catalog used by the administrative kit commands.
 */
public final class KitCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(KitCommands.class);
    private static final String USAGE =
            "/kit <id> | /kit [list] | /kit info <id> | /kit claim <id>";

    private KitCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the {@code /kit} command family and writes default kits when the section is absent.
     * <p>
     * The effective catalog combines the configured kits with the world kit rows loaded from the
     * separate SQLite database; world tombstones hide configured kits. The administrative
     * {@code /createkit}, {@code /delkit} and {@code /resetkit} commands are registered against the
     * same catalog. Kit definitions and messages are added to the command book root; the caller
     * persists that tree together with the other command groups.
     *
     * @param book     command book that owns the commands and their messages
     * @param database open database that stores kit claims and world kits
     * @throws NullPointerException if {@code book} or {@code database} is {@code null}
     */
    public static void register(CommandBook book, SqliteDatabase database) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(database, "Kit database cannot be null");
        book.messages(defaultMessages());
        if (book.root().node("kits").virtual()) {
            writeDefaultKits(book.root());
        }
        KitClaims claims = new KitClaims(database);
        WorldKits worldKits = new WorldKits(database);
        KitCatalog catalog = KitCatalog.install(book, effectiveKits(book, worldKits.load()), claims);
        book.add("kit", "kits,loadout", USAGE, "survivex.kit", 0,
                context -> execute(book, claims, catalog, context));
        KitAdminCommands.register(book, claims, worldKits, catalog);
    }

    private static String execute(CommandBook book, KitClaims claims, KitCatalog catalog,
                                  CommandContext context) {
        try {
            return dispatch(book, claims, catalog, context);
        } catch (RuntimeException ex) {
            LOGGER.warn("Kit command failed for '{}'", context.senderName(), ex);
            return book.text("failed");
        }
    }

    private static String dispatch(CommandBook book, KitClaims claims, KitCatalog catalog,
                                   CommandContext context) {
        if (context.player() == null) {
            return book.text("player-only");
        }
        String[] args = context.args();
        Instant now = Instant.now();
        Map<String, Kit> kits = catalog.snapshot();
        if (args.length == 0) {
            return list(book, context, claims, kits, now, null);
        }
        String subcommand = args[0].toLowerCase(Locale.ROOT);
        switch (subcommand) {
            case "list":
                return args.length > 2
                        ? usage(book)
                        : list(book, context, claims, kits, now, args.length == 2 ? args[1] : null);
            case "info":
                return args.length == 2 ? info(book, claims, context, kits, args[1]) : usage(book);
            case "claim":
                return args.length == 2
                        ? claim(book, claims, context, kits, now, args[1])
                        : usage(book);
            default:
                return args.length == 1
                        ? claim(book, claims, context, kits, now, args[0])
                        : usage(book);
        }
    }

    private static String list(CommandBook book, CommandContext context, KitClaims claims,
                               Map<String, Kit> kits, Instant now, String filter) {
        String filterId = filter == null ? null : Kit.canonicalId(filter);
        Map<String, KitClaims.ClaimState> states = claims.states(context.player().getUsername());
        List<String> entries = new ArrayList<>();
        for (Kit kit : kits.values()) {
            if (filterId != null && !filterId.equals(kit.id())) {
                continue;
            }
            if (!permitted(book, context, kit) || !kit.availableAt(now)) {
                continue;
            }
            KitClaims.ClaimState state =
                    states.getOrDefault(kit.id(), new KitClaims.ClaimState(0, null));
            KitClaims.Availability availability = claims.availability(kit, state, now);
            entries.add(listEntry(book, kit, availability));
        }
        if (entries.isEmpty()) {
            return book.text("kit-list-empty");
        }

        StringBuilder result = new StringBuilder(book.text("kit-list"));
        for (String entry : entries) {
            result.append('\n').append(entry);
        }
        return result.toString();
    }

    private static String listEntry(CommandBook book, Kit kit, KitClaims.Availability availability) {
        KitClaims.AvailabilityStatus status = availability.status();
        if (status == KitClaims.AvailabilityStatus.COOLDOWN) {
            return book.text("kit-list-cooldown", kit.id(), availability.retryAfterSeconds());
        }
        if (status == KitClaims.AvailabilityStatus.LIMIT) {
            return book.text("kit-list-limit", kit.id());
        }
        return book.text("kit-list-ready", kit.id());
    }

    private static String info(CommandBook book, KitClaims claims, CommandContext context,
                               Map<String, Kit> kits, String requestedId) {
        Kit kit = kits.get(Kit.canonicalId(requestedId));
        if (kit == null) {
            return book.text("kit-not-found", requestedId);
        }
        if (!permitted(book, context, kit)) {
            return book.text("denied");
        }
        KitClaims.ClaimState state = claims.state(context.player().getUsername(), kit.id());
        String message = book.text("kit-info", kit.id(), kit.cooldownSeconds(), state.uses(),
                kit.maxUses(), describeItems(kit));
        Instant from = kit.availableFrom();
        Instant until = kit.availableUntil();
        if (from == null && until == null) {
            return message + "\n" + book.text("kit-info-window-always");
        }
        Object fromText = from == null ? book.fragment("kit-info-window-open") : from.toString();
        Object untilText = until == null ? book.fragment("kit-info-window-open") : until.toString();
        return message + "\n" + book.text("kit-info-window", fromText, untilText);
    }

    private static String claim(CommandBook book, KitClaims claims, CommandContext context,
                                Map<String, Kit> kits, Instant now, String requestedId) {
        Kit kit = kits.get(Kit.canonicalId(requestedId));
        if (kit == null) {
            return book.text("kit-not-found", requestedId);
        }
        if (!permitted(book, context, kit)) {
            return book.text("denied");
        }
        if (!kit.availableAt(now)) {
            return book.text("kit-unavailable", kit.id());
        }
        String problem = preflight(book, kit, context.player());
        if (problem != null) {
            return problem;
        }
        KitClaims.Reservation reservation = claims.reserve(kit, context.player().getUsername(), now);
        if (reservation.status() == KitClaims.Status.LIMIT) {
            return book.text("kit-limit", kit.id(), kit.maxUses());
        }
        if (reservation.status() == KitClaims.Status.COOLDOWN) {
            return book.text("kit-cooldown", kit.id(), reservation.retryAfterSeconds());
        }
        return deliver(book, claims, context, kit, reservation);
    }

    private static String deliver(CommandBook book, KitClaims claims, CommandContext context,
                                  Kit kit, KitClaims.Reservation reservation) {
        String account = context.player().getUsername();
        ItemDelivery delivery = addItems(kit, context.player(), account);
        if (delivery.result() == Reward.Result.NONE) {
            claims.release(kit, account, reservation);
            return book.text("failed");
        }
        if (delivery.result() == Reward.Result.UNCERTAIN) {
            return delivery.exception()
                    ? book.text("kit-uncertain", kit.id())
                    : book.text("kit-partial", kit.id(), delivery.delivered(), delivery.requested());
        }
        RewardEvents.kitClaimed(context.player(), kit.id(), delivery.delivered());
        return book.text("kit-claimed", kit.id(), delivery.delivered());
    }

    /**
     * Adds the kit items to the player and reports the confirmed outcome.
     *
     * @param kit     kit whose items are added
     * @param player  player receiving the items
     * @param account account name used in diagnostic messages
     * @return confirmed delivery outcome with requested and delivered counts
     */
    static ItemDelivery addItems(Kit kit, IsoPlayer player, String account) {
        int requested = 0;
        for (int count : kit.items().values()) {
            requested += count;
        }
        int delivered = 0;
        try {
            for (Map.Entry<String, Integer> entry : kit.items().entrySet()) {
                delivered += ItemUtils.addItem(player, entry.getKey(), entry.getValue()).size();
            }
        } catch (RuntimeException ex) {
            // A failed add call may already have inserted some items, so the outcome stays uncertain.
            LOGGER.warn("Failed to deliver kit '{}' to '{}'", kit.id(), account, ex);
            return new ItemDelivery(Reward.Result.UNCERTAIN, delivered, requested, true);
        }
        if (delivered == 0) {
            return new ItemDelivery(Reward.Result.NONE, 0, requested, false);
        }
        if (delivered < requested) {
            LOGGER.warn("Kit '{}' partially delivered to '{}': {} of {} item(s)",
                    kit.id(), account, delivered, requested);
            return new ItemDelivery(Reward.Result.UNCERTAIN, delivered, requested, false);
        }
        return new ItemDelivery(Reward.Result.SUCCESS, delivered, requested, false);
    }

    /**
     * Confirmed outcome of adding kit items to a player inventory.
     *
     * @param result    confirmed delivery result
     * @param delivered number of items confirmed as added
     * @param requested number of items requested by the kit
     * @param exception whether an exception interrupted the add calls
     */
    record ItemDelivery(Reward.Result result, int delivered, int requested, boolean exception) {
    }

    private static boolean permitted(CommandBook book, CommandContext context, Kit kit) {
        if (kit.permission().isEmpty()) {
            return true;
        }
        return book.allowed(context, kit.permission());
    }

    static String preflight(CommandBook book, Kit kit, IsoPlayer player) {
        float totalWeight = 0.0f;
        for (Map.Entry<String, Integer> entry : kit.items().entrySet()) {
            String type = entry.getKey();
            Item script = ScriptManager.instance.FindItem(type);
            if (script == null || script.getObsolete() || !type.equals(script.getFullName())) {
                LOGGER.warn("Kit '{}' references invalid item type '{}'", kit.id(), type);
                return book.text("kit-broken", kit.id());
            }
            totalWeight += script.getActualWeight() * entry.getValue();
        }
        ItemContainer inventory = player.getInventory();
        if (inventory == null || !inventory.hasRoomFor(player, totalWeight)) {
            return book.text("kit-no-space", kit.id());
        }
        return null;
    }

    private static String describeItems(Kit kit) {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, Integer> entry : kit.items().entrySet()) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(entry.getKey()).append(" x").append(entry.getValue());
        }
        return builder.toString();
    }

    /**
     * Looks up one reward kit through the effective catalog without querying SQL.
     * <p>
     * A registered book returns the cached catalog, which includes world kits and disabled YAML
     * kits. Otherwise a canonical key is read directly from {@code kits.<id>}, and noncanonical or
     * missing keys fall back to the full scan so existing mixed-case configurations still work.
     *
     * @param book        command book that owns the kit configuration
     * @param canonicalId kit identifier to resolve; normalized with {@link Kit#canonicalId(String)}
     * @return parsed kit, or {@code null} when it is missing or malformed
     * @throws NullPointerException if {@code book} or {@code canonicalId} is {@code null}
     */
    static Kit lookupRewardKit(CommandBook book, String canonicalId) {
        Objects.requireNonNull(book, "Command book cannot be null");
        String id = Kit.canonicalId(canonicalId);
        if (id.isEmpty()) {
            return null;
        }
        KitCatalog catalog = KitCatalog.existing(book);
        if (catalog != null) {
            return catalog.get(id);
        }
        return lookupConfiguredKit(book, id);
    }

    /**
     * Checks whether a kit is available through the effective catalog of a command book.
     * <p>
     * Registered books use their cached catalog, which includes world kits and hides disabled YAML
     * kits, without querying SQL. A book whose kit commands were never registered falls back to the
     * YAML configuration.
     *
     * @param book  command book that owns the kit configuration
     * @param kitId identifier to resolve; normalized with {@link Kit#canonicalId(String)}
     * @return {@code true} when the kit exists in the effective catalog
     * @throws NullPointerException if {@code book} or {@code kitId} is {@code null}
     */
    public static boolean kitExists(CommandBook book, String kitId) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(kitId, "Kit id cannot be null");
        String id = Kit.canonicalId(kitId);
        if (id.isEmpty()) {
            return false;
        }
        KitCatalog catalog = KitCatalog.existing(book);
        if (catalog != null) {
            return catalog.contains(id);
        }
        return loadKits(book).containsKey(id);
    }

    /**
     * Clears the active kit claim delays of one player through the effective catalog.
     * <p>
     * Only kits that exist in the effective catalog and still have an active cooldown are updated.
     * Uses and use limits are preserved. When no kit commands were registered, the call changes
     * nothing and returns zero.
     *
     * @param book       command book that owns the kit configuration and commands
     * @param playerName player username whose claim delays are cleared
     * @param kitId      canonical or mixed-case kit identifier, or {@code null} for every kit
     * @param now        point in time used to decide whether a cooldown is still active
     * @return number of claim delays that were cleared
     * @throws NullPointerException if {@code book}, {@code playerName} or {@code now} is {@code null}
     */
    public static int resetClaimCooldowns(CommandBook book, String playerName, String kitId, Instant now) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(playerName, "Player name cannot be null");
        Objects.requireNonNull(now, "Reset time cannot be null");
        KitCatalog catalog = KitCatalog.existing(book);
        if (catalog == null || catalog.claims() == null) {
            return 0;
        }
        if (kitId == null) {
            return catalog.claims().resetActiveDelays(playerName, catalog.snapshot(), now);
        }
        Kit kit = catalog.get(Kit.canonicalId(kitId));
        if (kit == null) {
            return 0;
        }
        return catalog.claims().resetActiveDelays(playerName, Map.of(kit.id(), kit), now);
    }

    /**
     * Builds the effective catalog from YAML definitions and the world kit contribution.
     * <p>
     * A world kit replaces a configured kit with the same identifier. A tombstone hides the
     * configured kit and is never exposed as a claimable definition.
     *
     * @param book  command book that owns the YAML kit configuration
     * @param world loaded world kit snapshot
     * @return sorted canonical identifier to effective kit mapping
     * @throws NullPointerException if {@code book} or {@code world} is {@code null}
     */
    static Map<String, Kit> effectiveKits(CommandBook book, WorldKits.Snapshot world) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(world, "World kits cannot be null");
        Map<String, Kit> kits = new TreeMap<>(loadKits(book));
        for (String id : world.disabled()) {
            kits.remove(id);
        }
        for (Kit kit : world.enabled().values()) {
            kits.put(kit.id(), kit);
        }
        return kits;
    }

    private static Kit lookupConfiguredKit(CommandBook book, String id) {
        CommentedConfigurationNode section = book.root().node("kits");
        if (!section.isMap()) {
            return null;
        }
        CommentedConfigurationNode node = section.node(id);
        if (!node.virtual()) {
            try {
                return Kit.parse(id, node);
            } catch (IllegalArgumentException ex) {
                LOGGER.warn("Ignoring invalid kit '{}': {}", id, ex.getMessage());
                return null;
            }
        }
        return loadKits(book).get(id);
    }

    static Map<String, Kit> loadKits(CommandBook book) {
        Map<String, Kit> kits = new TreeMap<>();
        CommentedConfigurationNode section = book.root().node("kits");
        if (!section.isMap()) {
            return kits;
        }
        Map<String, CommentedConfigurationNode> entries = new TreeMap<>();
        for (Map.Entry<Object, ? extends CommentedConfigurationNode> entry : section.childrenMap().entrySet()) {
            entries.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        for (Map.Entry<String, CommentedConfigurationNode> entry : entries.entrySet()) {
            String id = entry.getKey();
            String canonical = Kit.canonicalId(id);
            if (!id.equals(canonical) && entries.containsKey(canonical)) {
                LOGGER.warn("Kit key '{}' is shadowed by canonical key '{}'", id, canonical);
                continue;
            }
            try {
                Kit kit = Kit.parse(id, entry.getValue());
                Kit previous = kits.putIfAbsent(kit.id(), kit);
                if (previous != null) {
                    LOGGER.warn("Kit '{}' duplicates canonical id '{}'; ignoring the later entry",
                            id, kit.id());
                }
            } catch (IllegalArgumentException ex) {
                LOGGER.warn("Ignoring invalid kit '{}': {}", id, ex.getMessage());
            }
        }
        return kits;
    }

    private static String usage(CommandBook book) {
        String registered = book.usage("kit");
        Object usage = registered == null || registered.isBlank() ? USAGE : book.syntax("kit");
        return book.text("kit-usage", usage);
    }

    private static void writeDefaultKits(CommentedConfigurationNode root) {
        CommentedConfigurationNode kits = root.node("kits");
        kits.comment("Kit definitions. Keys are canonical lowercase kit ids.");

        CommentedConfigurationNode starter = kits.node("starter");
        starter.node("permission").raw("");
        starter.node("permission").comment("Leave empty to make the kit public.");
        starter.node("cooldown-seconds").raw(300);
        starter.node("max-uses").raw(0);
        starter.node("max-uses").comment("0 means unlimited uses.");
        CommentedConfigurationNode starterItems = starter.node("items");
        starterItems.comment("Item full type to count (1..100 per type, at most 100 items per kit).");
        starterItems.node("Base.Apple").raw(3);
        starterItems.node("Base.WaterBottle").raw(2);
        starterItems.node("Base.Bandage").raw(2);

        CommentedConfigurationNode vip = kits.node("vip");
        vip.comment("Optional bounds: available-from and available-until accept ISO-8601 timestamps,\n"
                + "for example 2026-01-01T00:00:00Z. Omit a bound to leave that side open.");
        vip.node("permission").raw("survivex.kit.vip");
        vip.node("cooldown-seconds").raw(600);
        vip.node("max-uses").raw(10);
        CommentedConfigurationNode vipItems = vip.node("items");
        vipItems.node("Base.Axe").raw(1);
        vipItems.node("Base.Apple").raw(5);
        vipItems.node("Base.Bandage").raw(3);
    }

    private static Map<String, String> defaultMessages() {
        return Map.ofEntries(
                Map.entry("kit-usage", "Usage: {0}"),
                Map.entry("kit-not-found", "Kit '{0}' was not found."),
                Map.entry("kit-list", "Available kits:"),
                Map.entry("kit-list-ready", "{0}: ready"),
                Map.entry("kit-list-cooldown", "{0}: available in {1}s"),
                Map.entry("kit-list-limit", "{0}: use limit reached"),
                Map.entry("kit-list-empty", "No kits are available to you."),
                Map.entry("kit-info", "Kit {0}: cooldown {1}s, uses {2}, max uses {3}, items: {4}"),
                Map.entry("kit-info-window", "Availability: {0} to {1}"),
                Map.entry("kit-info-window-always", "Availability: always"),
                Map.entry("kit-info-window-open", "any time"),
                Map.entry("kit-claimed", "Claimed kit {0}: {1} item(s) delivered."),
                Map.entry("kit-uncertain",
                        "Kit {0} may have been partially delivered; the claim was consumed."),
                Map.entry("kit-partial", "Kit {0} delivered {1} of {2} item(s); the claim was consumed."),
                Map.entry("kit-cooldown", "Kit {0} is on cooldown for another {1}s."),
                Map.entry("kit-limit", "Kit {0} has reached its use limit of {1}."),
                Map.entry("kit-unavailable", "Kit {0} is not available right now."),
                Map.entry("kit-broken", "Kit {0} is misconfigured and cannot be claimed."),
                Map.entry("kit-no-space", "Not enough inventory space to claim kit {0}.")
        );
    }
}
