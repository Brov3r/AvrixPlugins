package io.github.brov3r.survivex.travel;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.api.utils.SafehouseUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.moderation.Restrictions;
import io.github.brov3r.survivex.player.Accounts;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.iso.areas.SafeHouse;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Registers the spawn, home, warp and teleport-request commands.
 * <p>
 * Travel to a stored location is delegated to {@link TravelEngine}, which validates the
 * destination and handles delayed moves. Teleport requests are tracked by {@link Requests} and
 * are removed when either participant disconnects.
 */
public final class TravelCommands {

    private static final String PERMISSION_SET_SPAWN = "survivex.setspawn";
    private static final String PERMISSION_DEL_SPAWN = "survivex.delspawn";
    private static final String PERMISSION_SET_WARP = "survivex.setwarp";
    private static final String PERMISSION_DEL_WARP = "survivex.delwarp";

    private static final int TRAVEL_COOLDOWN = 10;
    private static final int NO_COOLDOWN = 0;
    private static final long DEFAULT_REQUEST_SECONDS = 60L;
    private static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private static final String SPAWN_USAGE = "/spawn";
    private static final String SET_SPAWN_USAGE = "/setspawn";
    private static final String DEL_SPAWN_USAGE = "/delspawn";
    private static final String BACK_USAGE = "/back";
    private static final String HOMES_USAGE = "/homes";
    private static final String HOME_USAGE = "/home [name]";
    private static final String SET_HOME_USAGE = "/sethome [name]";
    private static final String DEL_HOME_USAGE = "/delhome [name]";
    private static final String HOME_OTHER_USAGE = "/homeother <player> [name]";
    private static final String RENAME_HOME_USAGE = "/renamehome <old> <new>";
    private static final String DEL_HOME_OTHER_USAGE = "/delhomeother <player> [name]";
    private static final String WARP_USAGE = "/warp [list|name]";
    private static final String SET_WARP_USAGE = "/setwarp <name>";
    private static final String DEL_WARP_USAGE = "/delwarp <name>";
    private static final String WARP_INFO_USAGE = "/warpinfo <name>";
    private static final String TPA_USAGE = "/tpa <user>|accept [here]|deny|cancel";
    private static final String TPAHERE_USAGE = "/tpahere <user>|cancel";
    private static final String TPHERE_USAGE = "/tphere <user>";
    private static final String SHOME_USAGE = "/shome";

    /**
     * Prevents instantiation of the command registrar.
     *
     * @throws UnsupportedOperationException always
     */
    private TravelCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the travel commands and their shared teleport-request listener.
     *
     * @param book   command book that owns registration, configuration and translations
     * @param places persisted spawn, home and warp store
     * @throws NullPointerException if {@code book} or {@code places} is null
     */
    public static void register(CommandBook book, Places places) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(places, "Travel store cannot be null");

        book.messages(messages());
        Homes homes = new Homes(places);
        HomeLimits homeLimits = HomeLimits.load(book.root());
        Requests requests = new Requests(requestSeconds(book));
        TravelEngine engine = new TravelEngine(book, places);
        EventManager.register(book.owner(), new DisconnectListener(requests));

        book.add("spawn", "tsp,sp", SPAWN_USAGE, "survivex.spawn", TRAVEL_COOLDOWN,
                context -> spawn(book, context, places, engine));
        book.add("setspawn", "setspawnpoint,ssp", SET_SPAWN_USAGE, PERMISSION_SET_SPAWN, NO_COOLDOWN,
                context -> setSpawn(book, context, places));
        book.add("delspawn", "delspawnpoint,dsp", DEL_SPAWN_USAGE, PERMISSION_DEL_SPAWN, NO_COOLDOWN,
                context -> delSpawn(book, context, places));
        book.add("back", "tback,b", BACK_USAGE, "survivex.back", TRAVEL_COOLDOWN,
                context -> back(book, context, places, engine));
        book.add("homes", "myhomes,hs", HOMES_USAGE, "survivex.homes", NO_COOLDOWN,
                context -> homes(book, context, homes, homeLimits));
        book.add("home", "thome,h", HOME_USAGE, "survivex.home", TRAVEL_COOLDOWN,
                context -> home(book, context, homes, engine));
        book.add("sethome", "sethomepoint,seth", SET_HOME_USAGE, "survivex.sethome", NO_COOLDOWN,
                context -> setHome(book, context, homes, homeLimits));
        book.add("delhome", "delhomepoint,dh", DEL_HOME_USAGE, "survivex.delhome", NO_COOLDOWN,
                context -> delHome(book, context, homes));
        book.add("homeother", "ho", HOME_OTHER_USAGE, "survivex.homeother", NO_COOLDOWN,
                context -> homeOther(book, context, homes, engine));
        book.add("renamehome", "rh", RENAME_HOME_USAGE, "survivex.renamehome", NO_COOLDOWN,
                context -> renameHome(book, context, homes));
        book.add("delhomeother", "dho", DEL_HOME_OTHER_USAGE, "survivex.delhomeother", NO_COOLDOWN,
                context -> delHomeOther(book, context, homes));
        book.add("warp", "twarp,wp", WARP_USAGE, "survivex.warp", TRAVEL_COOLDOWN,
                context -> warp(book, context, places, engine));
        book.add("setwarp", "addwarp,sw", SET_WARP_USAGE, PERMISSION_SET_WARP, NO_COOLDOWN,
                context -> setWarp(book, context, places));
        book.add("delwarp", "removewarp,dw", DEL_WARP_USAGE, PERMISSION_DEL_WARP, NO_COOLDOWN,
                context -> delWarp(book, context, places));
        book.add("warpinfo", "wpi", WARP_INFO_USAGE, "survivex.warpinfo", NO_COOLDOWN,
                context -> warpInfo(book, context, places));
        book.add("shome", "safehome", SHOME_USAGE, "survivex.shome", TRAVEL_COOLDOWN,
                context -> safehome(book, context, engine));
        book.add("tphere", "bring,tph", TPHERE_USAGE, "survivex.tphere", NO_COOLDOWN,
                context -> tphere(book, context, engine));
        book.add("tpahere", "callhere,tpah", TPAHERE_USAGE, "survivex.tpahere", NO_COOLDOWN,
                context -> tpahere(book, context, requests));
        book.add("tpa", "call,tprequest", TPA_USAGE, "survivex.tpa", NO_COOLDOWN,
                context -> tpa(book, context, engine, requests));
    }

    private static String spawn(CommandBook book, CommandContext context, Places places, TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("spawn");
        }

        Point spawn = places.spawn();
        if (spawn == null) {
            return book.text("travel-spawn-unset");
        }
        return engine.move(player, spawn, book.text("landing-target-spawn"));
    }

    private static String setSpawn(CommandBook book, CommandContext context, Places places) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("setspawn");
        }

        places.setSpawn(Point.of(player));
        return book.text("travel-spawn-set");
    }

    private static String delSpawn(CommandBook book, CommandContext context, Places places) {
        if (context.player() == null) {
            return book.text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("delspawn");
        }
        if (places.spawn() == null) {
            return book.text("travel-spawn-unset");
        }

        places.setSpawn(null);
        return book.text("travel-spawn-removed");
    }

    private static String back(CommandBook book, CommandContext context, Places places, TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("back");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }
        // A prisoner has no usable backtrack point: the stored one may be the cell itself.
        if (Restrictions.isJailed(username)) {
            return book.text(Restrictions.MSG_JAIL_NOTICE);
        }

        Point back = places.back(username);
        if (back == null) {
            return book.text("travel-back-unset");
        }
        return engine.move(player, back, book.text("landing-target-back"));
    }

    private static String homes(CommandBook book, CommandContext context, Homes homes,
                                HomeLimits limits) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("homes");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }

        List<String> names = homes.names(username);
        int limit = homeLimit(limits, player);
        if (names.isEmpty()) {
            return book.text("travel-homes-none", limit);
        }
        return book.text("travel-homes", names.size(), limit, String.join(", ", names));
    }

    private static String home(CommandBook book, CommandContext context, Homes homes, TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 1) {
            return book.usage("home");
        }
        String name = context.length() == 0 ? Homes.DEFAULT_HOME : context.getString(0, "").strip();
        if (!validHomeName(name)) {
            return book.text("travel-name-invalid");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }

        Point home = homes.find(username, name).orElse(null);
        if (home == null) {
            if (Homes.DEFAULT_HOME.equalsIgnoreCase(name)) {
                return book.text("travel-home-unset");
            }
            return book.text("travel-home-not-found", name);
        }
        String destination = Homes.DEFAULT_HOME.equalsIgnoreCase(name)
                ? book.text("landing-target-home-default")
                : book.text("landing-target-home", name);
        return engine.move(player, home, destination);
    }

    private static String setHome(CommandBook book, CommandContext context, Homes homes, HomeLimits limits) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 1) {
            return book.usage("sethome");
        }
        String name = context.length() == 0 ? Homes.DEFAULT_HOME : context.getString(0, "").strip();
        if (!validHomeName(name)) {
            return book.text("travel-name-invalid");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }

        int limit = homeLimit(limits, player);
        if (!homes.set(username, name, Point.of(player), limit)) {
            return book.text("travel-home-limit", limit);
        }
        if (Homes.DEFAULT_HOME.equalsIgnoreCase(name)) {
            return book.text("travel-home-set");
        }
        return book.text("travel-home-set-named", name);
    }

    private static String delHome(CommandBook book, CommandContext context, Homes homes) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 1) {
            return book.usage("delhome");
        }
        String name = context.length() == 0 ? Homes.DEFAULT_HOME : context.getString(0, "").strip();
        if (!validHomeName(name)) {
            return book.text("travel-name-invalid");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }
        if (!homes.delete(username, name)) {
            if (Homes.DEFAULT_HOME.equalsIgnoreCase(name)) {
                return book.text("travel-home-unset");
            }
            return book.text("travel-home-not-found", name);
        }
        if (Homes.DEFAULT_HOME.equalsIgnoreCase(name)) {
            return book.text("travel-home-removed");
        }
        return book.text("travel-home-removed-named", name);
    }

    private static String homeOther(CommandBook book, CommandContext context, Homes homes,
                                    TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        HomeTarget target = targetHome(book, context, "homeother");
        if (target.error() != null) {
            return target.error();
        }

        Point home = homes.find(target.username(), target.name()).orElse(null);
        if (home == null) {
            return missingHome(book, target, "travel-homeother-unset", "travel-homeother-not-found");
        }
        String destination = Homes.DEFAULT_HOME.equalsIgnoreCase(target.name())
                ? book.text("landing-target-home-other-default", target.username())
                : book.text("landing-target-home-other", target.username(), target.name());
        return engine.move(player, home, destination);
    }

    private static String renameHome(CommandBook book, CommandContext context, Homes homes) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() != 2) {
            return book.usage("renamehome");
        }
        String oldName = context.getString(0, "").strip();
        String newName = context.getString(1, "").strip();
        if (!validHomeName(oldName) || !validHomeName(newName)) {
            return book.text("travel-name-invalid");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }

        return switch (homes.rename(username, oldName, newName)) {
            case RENAMED -> book.text("travel-renamehome-success", oldName, newName);
            case NOT_FOUND -> book.text("travel-home-not-found", oldName);
            case CONFLICT -> book.text("travel-renamehome-exists", newName);
            default -> book.text("failed");
        };
    }

    private static String delHomeOther(CommandBook book, CommandContext context, Homes homes) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        HomeTarget target = targetHome(book, context, "delhomeother");
        if (target.error() != null) {
            return target.error();
        }
        if (!homes.delete(target.username(), target.name())) {
            return missingHome(book, target, "travel-homeother-unset", "travel-homeother-not-found");
        }
        if (Homes.DEFAULT_HOME.equalsIgnoreCase(target.name())) {
            return book.text("travel-homeother-removed", target.username());
        }
        return book.text("travel-homeother-removed-named", target.username(), target.name());
    }

    private static HomeTarget targetHome(CommandBook book, CommandContext context, String command) {
        if (context.length() < 1 || context.length() > 2) {
            return new HomeTarget(null, null, book.usage(command));
        }
        String username = context.getString(0, "").strip();
        if (Accounts.key(username) == null) {
            return new HomeTarget(null, null, book.text("not-found", username));
        }
        String name = context.length() == 1
                ? Homes.DEFAULT_HOME
                : context.getString(1, "").strip();
        if (!validHomeName(name)) {
            return new HomeTarget(null, null, book.text("travel-name-invalid"));
        }
        return new HomeTarget(username, name, null);
    }

    private static String missingHome(CommandBook book, HomeTarget target, String unsetKey,
                                      String notFoundKey) {
        if (Homes.DEFAULT_HOME.equalsIgnoreCase(target.name())) {
            return book.text(unsetKey, target.username());
        }
        return book.text(notFoundKey, target.username(), target.name());
    }

    /**
     * Parsed target of a command that reads or removes the home of another account.
     *
     * @param username account name supplied by the caller, or {@code null} on a validation error
     * @param name     requested home name, or {@code null} on a validation error
     * @param error    localized validation error, or {@code null} when the target is valid
     */
    private record HomeTarget(String username, String name, String error) {
    }

    private static String safehome(CommandBook book, CommandContext context, TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 0) {
            return book.usage("shome");
        }
        SafeHouse safehouse = SafehouseUtils.getForPlayer(player);
        if (safehouse == null) {
            return book.text("travel-shome-none");
        }
        return engine.moveToSafehouse(player, safehouse, book.text("landing-target-safehouse"));
    }

    private static String tphere(CommandBook book, CommandContext context, TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() != 1) {
            return book.usage("tphere");
        }
        String targetName = context.getString(0, "").strip();
        IsoPlayer target = Accounts.online(targetName).orElse(null);
        if (target == null) {
            return book.text("not-found", targetName);
        }
        String resolved = username(target);
        String actor = username(player);
        if (resolved == null || actor == null) {
            return book.text("failed");
        }
        if (target == player || Accounts.key(resolved).equals(Accounts.key(actor))) {
            return book.text("travel-tphere-self");
        }
        TravelEngine.MoveResult result = engine.moveAndNotify(target, Point.of(player),
                book.text("landing-target-player", actor));
        if (!result.started()) {
            return book.text("travel-tphere-failed", resolved);
        }
        if (result.waiting()) {
            return book.text("travel-tphere-pending", resolved);
        }
        return book.text("travel-tphere-success", resolved);
    }

    private static String tpahere(CommandBook book, CommandContext context, Requests requests) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() != 1) {
            return book.usage("tpahere");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }
        String action = context.getString(0, "").strip();
        if ("cancel".equalsIgnoreCase(action)) {
            return cancelHere(book, username, requests);
        }
        if (CommandManager.getDescriptor("tpa") == null) {
            return book.text("travel-tpa-disabled");
        }
        return request(book, username, action, requests, true);
    }

    private static String warp(CommandBook book, CommandContext context, Places places, TravelEngine engine) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 1) {
            return book.usage("warp");
        }

        String name = context.getString(0, "").strip();
        if (name.isEmpty() || "list".equalsIgnoreCase(name)) {
            return warpList(book, places);
        }
        if (!validName(name)) {
            return book.text("travel-name-invalid");
        }

        Point warp = places.warp(name);
        if (warp == null) {
            return book.text("travel-warp-not-found", name);
        }
        return engine.move(player, warp, book.text("landing-target-warp", name));
    }

    private static String warpList(CommandBook book, Places places) {
        List<String> warps = places.warps();
        if (warps.isEmpty()) {
            return book.text("travel-warp-none");
        }
        return book.text("travel-warp-list", String.join(", ", warps));
    }

    private static String setWarp(CommandBook book, CommandContext context, Places places) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() != 1) {
            return book.usage("setwarp");
        }

        String name = context.getString(0, "").strip();
        if (!validName(name)) {
            return book.text("travel-name-invalid");
        }
        places.setWarp(name, Point.of(player));
        return book.text("travel-warp-set", name);
    }

    private static String delWarp(CommandBook book, CommandContext context, Places places) {
        if (context.player() == null) {
            return book.text("player-only");
        }
        if (context.length() != 1) {
            return book.usage("delwarp");
        }

        String name = context.getString(0, "").strip();
        if (!validName(name)) {
            return book.text("travel-name-invalid");
        }
        if (places.warp(name) == null) {
            return book.text("travel-warp-not-found", name);
        }
        places.setWarp(name, null);
        return book.text("travel-warp-removed", name);
    }

    private static String warpInfo(CommandBook book, CommandContext context, Places places) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() != 1) {
            return book.usage("warpinfo");
        }

        String name = context.getString(0, "").strip();
        if (!validName(name)) {
            return book.text("travel-name-invalid");
        }
        Point warp = places.warp(name);
        if (warp == null) {
            return book.text("travel-warp-not-found", name);
        }
        return book.text("travel-warp-info", name, warp.x(), warp.y(), warp.z());
    }

    private static String tpa(CommandBook book, CommandContext context, TravelEngine engine,
                              Requests requests) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() == 0) {
            return book.usage("tpa");
        }
        String username = username(player);
        if (username == null) {
            return book.text("failed");
        }

        String action = context.getString(0, "").strip();
        if (action.isEmpty()) {
            return book.usage("tpa");
        }
        if ("accept".equalsIgnoreCase(action)) {
            if (context.length() == 1) {
                return accept(book, player, username, engine, requests);
            }
            if (context.length() == 2 && "here".equalsIgnoreCase(context.getString(1, "").strip())) {
                return acceptHere(book, player, username, engine, requests);
            }
            return book.usage("tpa");
        }
        if (context.length() > 1) {
            return book.usage("tpa");
        }
        if ("deny".equalsIgnoreCase(action)) {
            return deny(book, username, requests);
        }
        if ("cancel".equalsIgnoreCase(action)) {
            return cancel(book, username, requests);
        }
        return request(book, username, action, requests, false);
    }

    private static String request(CommandBook book, String sender, String targetName,
                                  Requests requests, boolean here) {
        IsoPlayer target = Accounts.online(targetName).orElse(null);
        if (target == null) {
            return book.text("not-found", targetName);
        }
        String targetUsername = username(target);
        if (targetUsername == null) {
            return book.text("failed");
        }
        // The target has to run /tpa to accept either request direction.
        if (!mayExecute(target, "tpa")) {
            return book.text("travel-tpa-target-denied", targetUsername);
        }

        Requests.Result result = here
                ? requests.requestHere(sender, targetUsername)
                : requests.request(sender, targetUsername);
        return switch (result.outcome()) {
            case CREATED -> {
                ChatOutput.send(target, book.text(
                        here ? "travel-tpahere-received" : "travel-tpa-received",
                        sender, requests.seconds()));
                yield book.text(here ? "travel-tpahere-sent" : "travel-tpa-sent", targetUsername);
            }
            case SELF -> book.text("travel-tpa-self");
            case SENDER_BUSY -> book.text("travel-tpa-busy-sender");
            case RECIPIENT_BUSY -> book.text("travel-tpa-busy-target", targetUsername);
            default -> book.text("failed");
        };
    }

    private static String accept(CommandBook book, IsoPlayer recipient, String username,
                                 TravelEngine engine, Requests requests) {
        Requests.Result result = requests.accept(username, Requests.Direction.TO_RECIPIENT);
        if (!result.success()) {
            if (result.outcome() == Requests.Outcome.WRONG_DIRECTION) {
                return book.text("travel-tpa-accept-here-hint");
            }
            return book.text("travel-tpa-no-request");
        }

        IsoPlayer sender = Accounts.online(result.sender()).orElse(null);
        if (sender == null) {
            return book.text("travel-tpa-offline", result.sender());
        }
        // A pending request can outlive a permission change; re-check the configured tpa node.
        if (!mayExecute(sender, "tpa")) {
            return book.text("denied");
        }

        String failure = engine.startTpa(sender, recipient, TravelCommands::mayTeleport);
        if (failure != null) {
            return failure;
        }
        return book.text("travel-tpa-accepted-target", result.sender());
    }

    private static String acceptHere(CommandBook book, IsoPlayer recipient, String username,
                                     TravelEngine engine, Requests requests) {
        Requests.Result result = requests.accept(username, Requests.Direction.TO_SENDER);
        if (!result.success()) {
            if (result.outcome() == Requests.Outcome.WRONG_DIRECTION) {
                return book.text("travel-tpa-accept-normal-hint");
            }
            return book.text("travel-tpa-no-request");
        }

        IsoPlayer sender = Accounts.online(result.sender()).orElse(null);
        if (sender == null) {
            return book.text("travel-tpa-offline", result.sender());
        }
        if (!mayExecute(sender, "tpahere") || !mayExecute(recipient, "tpa")) {
            return book.text("denied");
        }

        String failure = engine.startTpa(recipient, sender,
                player -> player == sender ? mayExecute(player, "tpahere") : mayExecute(player, "tpa"));
        if (failure != null) {
            return failure;
        }
        return book.text("travel-tpahere-accepted-target", result.sender());
    }

    private static boolean mayTeleport(IsoPlayer player) {
        return mayExecute(player, "tpa");
    }

    /**
     * Checks whether a player may currently run a registered command.
     *
     * @param player  player to check
     * @param command primary command name
     * @return {@code true} if the command is registered and its permission is granted
     */
    private static boolean mayExecute(IsoPlayer player, String command) {
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        if (connection == null) {
            return false;
        }
        CommandDescriptor descriptor = CommandManager.getDescriptor(command);
        return descriptor != null
                && CommandManager.canExecute(descriptor, CommandSource.player(connection, player));
    }

    private static String deny(CommandBook book, String username, Requests requests) {
        Requests.Result result = requests.deny(username);
        if (!result.success()) {
            return book.text("travel-tpa-no-request");
        }

        IsoPlayer requester = Accounts.online(result.sender()).orElse(null);
        if (requester != null) {
            ChatOutput.send(requester,
                    book.text("travel-tpa-denied", result.recipient()));
        }
        return book.text("travel-tpa-denied-target", result.sender());
    }

    private static String cancel(CommandBook book, String username, Requests requests) {
        return cancel(book, username, requests, null);
    }

    private static String cancelHere(CommandBook book, String username, Requests requests) {
        return cancel(book, username, requests, Requests.Direction.TO_SENDER);
    }

    private static String cancel(CommandBook book, String username, Requests requests,
                                 Requests.Direction direction) {
        Requests.Result result = requests.cancel(username, direction);
        if (!result.success()) {
            if (result.outcome() == Requests.Outcome.WRONG_DIRECTION) {
                return book.text("travel-tpa-no-here-request");
            }
            return book.text("travel-tpa-no-request");
        }

        IsoPlayer recipient = Accounts.online(result.recipient()).orElse(null);
        if (recipient != null) {
            ChatOutput.send(recipient,
                    book.text("travel-tpa-cancelled", result.sender()));
        }
        return book.text("travel-tpa-cancelled-target", result.recipient());
    }

    private static String username(IsoPlayer player) {
        String username = player.getUsername();
        if (username == null || username.isBlank()) {
            return null;
        }
        return username.strip();
    }

    private static boolean validName(String name) {
        // "list" selects the listing and "help" is intercepted by the command book.
        return !"list".equalsIgnoreCase(name) && !"help".equalsIgnoreCase(name)
                && NAME_PATTERN.matcher(name).matches();
    }

    /**
     * Checks whether a name may be used for a home.
     * <p>
     * {@code help} is rejected because the command book treats it as help output, so it could
     * never be addressed by a later command.
     *
     * @param name candidate home name
     * @return {@code true} when the name is a valid, addressable home name
     */
    static boolean validHomeName(String name) {
        return name != null && !"help".equalsIgnoreCase(name)
                && NAME_PATTERN.matcher(name).matches();
    }

    private static int homeLimit(HomeLimits limits, IsoPlayer player) {
        return limits.resolve(node -> PermissionsManager.hasPermission(player, node));
    }

    private static long requestSeconds(CommandBook book) {
        CommentedConfigurationNode node = book.root().node("travel", "request-seconds");
        if (node.virtual()) {
            node.raw(DEFAULT_REQUEST_SECONDS);
        }
        Object raw = node.raw();
        return raw instanceof Number number ? number.longValue() : DEFAULT_REQUEST_SECONDS;
    }

    private static Map<String, String> messages() {
        return Map.ofEntries(
                Map.entry("travel-spawn-set", "Spawn point has been set."),
                Map.entry("travel-spawn-removed", "Spawn point has been removed."),
                Map.entry("travel-spawn-unset", "Spawn point is not set."),
                Map.entry("travel-back-unset", "You have no previous location to return to."),
                Map.entry("travel-homes", "Your homes ({0}/{1}): {2}"),
                Map.entry("travel-homes-none", "You have no homes set. Your limit is {0}."),
                Map.entry("travel-home-set", "Home point has been set."),
                Map.entry("travel-home-set-named", "Home \"{0}\" has been set."),
                Map.entry("travel-home-removed", "Home point has been removed."),
                Map.entry("travel-home-removed-named", "Home \"{0}\" has been removed."),
                Map.entry("travel-home-unset", "You do not have a home point set."),
                Map.entry("travel-home-not-found", "Home \"{0}\" was not found."),
                Map.entry("travel-home-limit", "You have reached your home limit of {0}."),
                Map.entry("travel-homeother-unset", "{0} does not have a home point set."),
                Map.entry("travel-homeother-not-found", "{0} does not have home \"{1}\"."),
                Map.entry("travel-homeother-removed", "Removed the home point of {0}."),
                Map.entry("travel-homeother-removed-named", "Removed home \"{1}\" of {0}."),
                Map.entry("travel-renamehome-success", "Home \"{0}\" has been renamed to \"{1}\"."),
                Map.entry("travel-renamehome-exists", "Home \"{0}\" already exists."),
                Map.entry("travel-warp-info", "Warp \"{0}\" is at {1}, {2}, {3}."),
                Map.entry("travel-warp-set", "Warp \"{0}\" has been saved."),
                Map.entry("travel-warp-removed", "Warp \"{0}\" has been removed."),
                Map.entry("travel-warp-not-found", "Warp \"{0}\" was not found."),
                Map.entry("travel-warp-list", "Available warps: {0}"),
                Map.entry("travel-warp-none", "No warps are defined."),
                Map.entry("travel-name-invalid",
                        "Invalid name. Use 1-32 letters, digits, underscores or dashes."),
                Map.entry("travel-tpa-self", "You cannot send a teleport request to yourself."),
                Map.entry("travel-tpa-disabled", "Teleport requests are disabled on this server."),
                Map.entry("travel-tpa-sent", "Teleport request sent to {0}."),
                Map.entry("travel-tpa-received",
                        "{0} wants to teleport to you. Use /tpa accept or /tpa deny within {1} seconds."),
                Map.entry("travel-tpahere-sent",
                        "Request sent to {0}. They will teleport to you when they accept."),
                Map.entry("travel-tpahere-received",
                        "{0} wants you to teleport to them. Use /tpa accept here or /tpa deny "
                                + "within {1} seconds."),
                Map.entry("travel-tpahere-accepted-target",
                        "You accepted {0}'s request to teleport to them."),
                Map.entry("travel-tpa-wait", "Teleporting in {0} second(s)."),
                Map.entry("travel-tpa-wait-still", "Teleporting in {0} second(s). Stand still."),
                Map.entry("travel-tpa-moved", "Teleport cancelled because you moved."),
                Map.entry("travel-tpa-interrupted", "Teleport cancelled."),
                Map.entry("travel-tpa-busy-sender", "You already have an outstanding teleport request."),
                Map.entry("travel-tpa-busy-target", "{0} already has an outstanding teleport request."),
                Map.entry("travel-tpa-target-denied", "{0} cannot accept teleport requests."),
                Map.entry("travel-tpa-no-request", "You have no pending teleport request."),
                Map.entry("travel-tpa-no-here-request",
                        "You have no pending /tpahere request to cancel."),
                Map.entry("travel-tpa-accept-here-hint",
                        "This is a /tpahere request. Use /tpa accept here to accept it."),
                Map.entry("travel-tpa-accept-normal-hint",
                        "This is a normal teleport request. Use /tpa accept to accept it."),
                Map.entry("travel-tpa-accepted-target", "You accepted {0}'s teleport request."),
                Map.entry("travel-tpa-denied", "{0} denied your teleport request."),
                Map.entry("travel-tpa-denied-target", "You denied {0}'s teleport request."),
                Map.entry("travel-tpa-cancelled", "{0} cancelled their teleport request."),
                Map.entry("travel-tpa-cancelled-target", "You cancelled your teleport request to {0}."),
                Map.entry("travel-tpa-offline", "{0} is no longer online."),
                Map.entry("travel-tphere-self", "You cannot bring yourself to your own position."),
                Map.entry("travel-tphere-success", "Brought {0} to your position."),
                Map.entry("travel-tphere-pending", "Preparing to bring {0} to your position."),
                Map.entry("travel-tphere-failed", "{0} could not be moved to your position."),
                Map.entry("travel-shome-none", "You are not a member of any safehouse.")
        );
    }

    /**
     * Removes pending requests when a player disconnects.
     */
    private static final class DisconnectListener {

        private final Requests requests;

        private DisconnectListener(Requests requests) {
            this.requests = requests;
        }

        /**
         * Drops any request involving the disconnecting player.
         *
         * @param player player leaving the server
         */
        @SubscribeEvent(AvrixEvents.PLAYER_DISCONNECT)
        private void onPlayerDisconnect(IsoPlayer player) {
            if (player == null) {
                return;
            }
            String username = username(player);
            if (username != null) {
                requests.remove(username);
            }
        }
    }
}
