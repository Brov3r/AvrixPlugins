package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.api.utils.WorldDistanceUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Registers player information commands and the player reporting commands.
 * <p>
 * Root permissions are declared only through command metadata, so server owners can change them in
 * the generated configuration. Cross-player queries still require the corresponding
 * {@code .others} permission. Console senders may use information commands that do not need a
 * sender position, while {@code /near} and {@code /report} require an in-game player.
 */
public final class InfoCommands {

    private static final String BROADCAST_PERMISSION = "survivex.broadcast";
    private static final String WHOIS_PERMISSION = "survivex.whois";
    private static final String GETPOS_PERMISSION = "survivex.getpos";
    private static final String PING_PERMISSION = "survivex.ping";
    private static final String NEAR_PERMISSION = "survivex.near";
    private static final String RULES_PERMISSION = "survivex.rules";
    private static final String DISCORD_PERMISSION = "survivex.discord";
    private static final String GETPOS_OTHERS_PERMISSION = "survivex.getpos.others";
    private static final String PING_OTHERS_PERMISSION = "survivex.ping.others";
    private static final String NEAR_OTHERS_PERMISSION = "survivex.near.others";

    private static final int MAX_NEAR_ENTRIES = 15;
    private static final int DEFAULT_NEAR_RADIUS = 15;
    private static final int DEFAULT_NEAR_MAX_RADIUS = 50;

    /**
     * Prevents instantiation of the command registration helper.
     *
     * @throws UnsupportedOperationException always
     */
    private InfoCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Adds the information commands and the report commands to the command book.
     *
     * @param book    command book that owns registration, messages and permissions
     * @param reports open database used as the private report store
     * @throws NullPointerException if {@code book} or {@code reports} is {@code null}
     */
    public static void register(CommandBook book, SqliteDatabase reports) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(reports, "Report database cannot be null");

        ensureNearDefaults(book);
        book.messages(defaultMessages());

        book.add("broadcast", "bc,announce", "broadcast <message>", BROADCAST_PERMISSION, 0,
                context -> broadcast(book, context));
        book.add("whois", "inspect", "whois <user>", WHOIS_PERMISSION, 0,
                context -> whois(book, context));
        book.add("getpos", "pos,coords", "getpos [user]", GETPOS_PERMISSION, 0,
                context -> getPos(book, context));
        book.add("ping", "latency", "ping [user]", PING_PERMISSION, 0,
                context -> ping(book, context));
        book.add("near", "nearby", "near [radius] [user]", NEAR_PERMISSION, 0,
                context -> near(book, context));
        book.add("rules", "rulebook", "rules", RULES_PERMISSION, 0,
                context -> zeroArgumentInfo(book, context, "rules", "info-rules-usage", "info-rules"));
        book.add("discord", "dc", "discord", DISCORD_PERMISSION, 0,
                context -> zeroArgumentInfo(book, context, "discord", "info-discord-usage", "info-discord"));

        Reports.register(book, reports);
    }

    private static void ensureNearDefaults(CommandBook book) {
        CommentedConfigurationNode defaultRadius = book.root().node("near", "default");
        if (defaultRadius.virtual()) {
            defaultRadius.raw(DEFAULT_NEAR_RADIUS);
        }

        CommentedConfigurationNode maxRadius = book.root().node("near", "max");
        if (maxRadius.virtual()) {
            maxRadius.raw(DEFAULT_NEAR_MAX_RADIUS);
        }
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("info-broadcast-usage", "Usage: /{0}");
        messages.put("info-broadcast-sent", "Announcement sent.");
        messages.put("info-whois-usage", "Usage: /{0}");
        messages.put("info-whois-role-none", "none");
        messages.put("info-whois-ping-unavailable", "n/a");
        messages.put("info-whois-format",
                "{0} | role: {1} | online ID: {2} | ping: {3} | coords: {4}, {5}, {6}");
        messages.put("info-getpos-usage", "Usage: /{0}");
        messages.put("info-getpos-format", "{0} is at {1}, {2}, {3}.");
        messages.put("info-ping-usage", "Usage: /{0}");
        messages.put("info-ping-format", "{0}'s ping is {1} ms.");
        messages.put("info-ping-unavailable", "Ping information for {0} is unavailable.");
        messages.put("info-near-usage", "Usage: /{0}");
        messages.put("info-near-invalid-radius", "Radius must be a positive number up to {0}.");
        messages.put("info-near-header", "Players within {0} blocks of {1}:");
        messages.put("info-near-entry", "- {0} ({1} blocks)");
        messages.put("info-near-empty", "No visible players within {0} blocks of {1}.");
        messages.put("info-near-truncated", "Only the nearest {0} players are shown.");
        messages.put("info-near-shown", "Displayed {0} nearby player(s).");
        messages.put("info-rules-usage", "Usage: /{0}");
        messages.put("info-rules", "1. No griefing. 2. No cheating. 3. Respect other players.");
        messages.put("info-discord-usage", "Usage: /{0}");
        messages.put("info-discord", "The Discord invite is not configured.");
        return messages;
    }

    private static String broadcast(CommandBook book, CommandContext context) {
        if (context.length() < 1) {
            return book.text("info-broadcast-usage", book.syntax("broadcast"));
        }

        String message = context.joinArgs(0).strip();
        if (message.isEmpty()) {
            return book.text("info-broadcast-usage", book.syntax("broadcast"));
        }

        if (!ChatOutput.alert(message)) {
            return book.text("failed");
        }
        return book.text("info-broadcast-sent");
    }

    private static String whois(CommandBook book, CommandContext context) {
        if (context.length() != 1) {
            return book.text("info-whois-usage", book.syntax("whois"));
        }

        String username = context.getString(0, "").strip();
        if (username.isEmpty()) {
            return book.text("info-whois-usage", book.syntax("whois"));
        }

        Optional<IsoPlayer> found = Accounts.online(username);
        if (found.isEmpty()) {
            return book.text("not-found", username);
        }

        IsoPlayer target = found.get();
        Role role = target.getRole();
        Object roleName = role == null ? book.fragment("info-whois-role-none") : role.getName();
        String pingText = PlayerLookupUtils.getConnection(target)
                .map(connection -> connection.getAveragePing() + " ms")
                .orElse(null);
        Object ping = pingText == null ? book.fragment("info-whois-ping-unavailable") : pingText;

        return book.text("info-whois-format", target.getUsername(), roleName, target.getOnlineID(), ping,
                coordinate(target.getX()), coordinate(target.getY()), coordinate(target.getZ()));
    }

    private static String getPos(CommandBook book, CommandContext context) {
        if (context.length() > 1) {
            return book.text("info-getpos-usage", book.syntax("getpos"));
        }

        Target target = resolveTarget(book, context, GETPOS_OTHERS_PERMISSION, context.getString(0, ""));
        if (target.error() != null) {
            return target.error();
        }

        IsoPlayer player = target.player();
        return book.text("info-getpos-format", player.getUsername(), coordinate(player.getX()),
                coordinate(player.getY()), coordinate(player.getZ()));
    }

    private static String ping(CommandBook book, CommandContext context) {
        if (context.length() > 1) {
            return book.text("info-ping-usage", book.syntax("ping"));
        }

        Target target = resolveTarget(book, context, PING_OTHERS_PERMISSION, context.getString(0, ""));
        if (target.error() != null) {
            return target.error();
        }

        IsoPlayer player = target.player();
        Optional<Integer> averagePing = PlayerLookupUtils.getConnection(player)
                .map(connection -> connection.getAveragePing());
        if (averagePing.isEmpty()) {
            return book.text("info-ping-unavailable", player.getUsername());
        }

        return book.text("info-ping-format", player.getUsername(), averagePing.get());
    }

    private static String near(CommandBook book, CommandContext context) {
        if (context.length() > 2) {
            return book.text("info-near-usage", book.syntax("near"));
        }
        String rejection = requirePlayer(book, context);
        if (rejection != null) {
            return rejection;
        }

        int maxRadius = Math.max(1, nearRadius(book.root().node("near", "max").raw(), DEFAULT_NEAR_MAX_RADIUS));
        int defaultRadius = Math.min(maxRadius,
                Math.max(1, nearRadius(book.root().node("near", "default").raw(), DEFAULT_NEAR_RADIUS)));
        int radius = defaultRadius;
        String username = "";

        if (context.length() == 1) {
            Optional<Integer> parsedRadius = context.getInt(0);
            if (parsedRadius.isPresent()) {
                radius = parsedRadius.get();
            } else {
                username = context.getString(0, "");
            }
        } else if (context.length() == 2) {
            Optional<Integer> parsedRadius = context.getInt(0);
            if (parsedRadius.isEmpty()) {
                return book.text("info-near-invalid-radius", maxRadius);
            }
            radius = parsedRadius.get();
            username = context.getString(1, "");
        }

        if (radius <= 0) {
            return book.text("info-near-invalid-radius", maxRadius);
        }
        radius = Math.min(radius, maxRadius);

        Target target = resolveTarget(book, context, NEAR_OTHERS_PERMISSION, username);
        if (target.error() != null) {
            return target.error();
        }

        IsoPlayer center = target.player();
        List<IsoPlayer> nearby = WorldDistanceUtils.getPlayersWithinRadius(center.getX(), center.getY(), radius)
                .stream()
                .filter(candidate -> candidate != center && !candidate.isInvisible())
                .toList();
        if (nearby.isEmpty()) {
            return book.text("info-near-empty", radius, center.getUsername());
        }

        IsoPlayer viewer = context.player();
        ChatOutput.send(viewer, book.text("info-near-header", radius, center.getUsername()));
        int shown = Math.min(nearby.size(), MAX_NEAR_ENTRIES);
        for (int index = 0; index < shown; index++) {
            IsoPlayer candidate = nearby.get(index);
            double distance = WorldDistanceUtils.distance2D(
                    center.getX(), center.getY(), candidate.getX(), candidate.getY());
            ChatOutput.send(viewer,
                    book.text("info-near-entry", candidate.getUsername(), coordinate(distance)));
        }
        if (nearby.size() > shown) {
            ChatOutput.send(viewer, book.text("info-near-truncated", shown));
        }
        return book.text("info-near-shown", shown);
    }

    private static String zeroArgumentInfo(
            CommandBook book,
            CommandContext context,
            String name,
            String usageKey,
            String messageKey
    ) {
        if (context.length() > 0) {
            return book.text(usageKey, book.syntax(name));
        }
        return book.text(messageKey);
    }

    private static String requirePlayer(CommandBook book, CommandContext context) {
        return context.player() == null ? book.text("player-only") : null;
    }

    private static Target resolveTarget(
            CommandBook book,
            CommandContext context,
            String othersPermission,
            String username
    ) {
        IsoPlayer self = context.player();
        String cleanName = username == null ? "" : username.strip();
        if (cleanName.isEmpty()) {
            return self == null
                    ? new Target(null, book.text("player-only"))
                    : new Target(self, null);
        }

        Optional<IsoPlayer> found = Accounts.online(cleanName);
        if (found.isEmpty()) {
            return new Target(null, book.text("not-found", cleanName));
        }

        IsoPlayer target = found.get();
        if (target != self && !book.allowed(context, othersPermission)) {
            return new Target(null, book.text("denied"));
        }
        return new Target(target, null);
    }

    private static String coordinate(float value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String coordinate(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static int nearRadius(Object rawValue, int fallback) {
        if (rawValue instanceof Number number) {
            long value = number.longValue();
            if (value >= 1L && value <= Integer.MAX_VALUE) {
                return (int) value;
            }
        }
        return fallback;
    }

    private record Target(IsoPlayer player, String error) {
    }
}
