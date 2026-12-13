package io.github.brov3r.survivex.access;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.permissions.PlayerPermission;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Registers the personal permission management command.
 * <p>
 * The command operates on username or SteamID64 identifiers through the Avrix permissions
 * service. Each subcommand additionally requires {@code survivex.perm.<subcommand>}, while the
 * command itself requires {@code survivex.perm}. Replies come from the shared command book, so
 * every message can be translated in {@code config.yml}.
 */
public final class PermissionCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(PermissionCommands.class);

    private static final String COMMAND = "perm";
    private static final String PERMISSION = "survivex.perm";
    private static final String OPERATION_PREFIX = "survivex.perm.";
    private static final String DENIED = "denied";
    private static final String FAILED = "failed";
    private static final String NOT_FOUND = "not-found";

    private static final String MSG_ACCOUNT_INVALID = "perm-account-invalid";
    private static final String MSG_CHECK_ALLOWED = "perm-check-allowed";
    private static final String MSG_CHECK_DENIED = "perm-check-denied";
    private static final String MSG_DURATION_INVALID = "perm-duration-invalid";
    private static final String MSG_GRANT_PERMANENT = "perm-grant-permanent";
    private static final String MSG_GRANT_TEMPORARY = "perm-grant-temporary";
    private static final String MSG_LIST_EMPTY = "perm-list-empty";
    private static final String MSG_LIST_ENTRY = "perm-list-entry";
    private static final String MSG_LIST_ENTRY_PERMANENT = "perm-list-entry-permanent";
    private static final String MSG_LIST_HEADER = "perm-list-header";
    private static final String MSG_NODE_INVALID = "perm-node-invalid";
    private static final String MSG_REVOKE_NONE = "perm-revoke-none";
    private static final String MSG_REVOKE_SUCCESS = "perm-revoke-success";

    private static final String USAGE = "perm list <account> | perm grant <account> <node> [duration] "
            + "| perm revoke <account> <node> | perm check <online-player> <node>";

    private static final int MAX_ACCOUNT_LENGTH = 64;
    private static final int MAX_NODE_LENGTH = 128;
    private static final Pattern NODE_PATTERN = Pattern.compile("-?[A-Za-z0-9_*][A-Za-z0-9_.*-]*");

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry(MSG_ACCOUNT_INVALID, "Invalid account '{0}'. Use a username or SteamID64."),
            Map.entry(MSG_CHECK_ALLOWED, "{0} has permission {1}."),
            Map.entry(MSG_CHECK_DENIED, "{0} does not have permission {1}."),
            Map.entry(MSG_DURATION_INVALID,
                    "Invalid duration '{0}'. Use s, m, h, d or w, for example 1d12h."),
            Map.entry(MSG_GRANT_PERMANENT, "Granted permission {1} to {0} permanently."),
            Map.entry(MSG_GRANT_TEMPORARY, "Granted permission {1} to {0} until {2}."),
            Map.entry(MSG_LIST_EMPTY, "{0} has no personal permissions."),
            Map.entry(MSG_LIST_ENTRY, "- {0} (expires {1})"),
            Map.entry(MSG_LIST_ENTRY_PERMANENT, "- {0} (permanent)"),
            Map.entry(MSG_LIST_HEADER, "Personal permissions for {0} ({1}):"),
            Map.entry(MSG_NODE_INVALID, "Invalid permission node '{0}'."),
            Map.entry(MSG_REVOKE_NONE, "No direct grant of {1} could be revoked for {0}."),
            Map.entry(MSG_REVOKE_SUCCESS, "Revoked permission {1} from {0}.")
    );

    /**
     * Prevents instantiation of the command registration utility.
     *
     * @throws UnsupportedOperationException always
     */
    private PermissionCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the {@code /perm} command and its message defaults.
     *
     * @param book shared command book that owns registration, permissions and messages
     * @throws NullPointerException if {@code book} is {@code null}
     */
    public static void register(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        book.messages(MESSAGES);
        book.add(COMMAND, "perms", USAGE, PERMISSION, 0, context -> execute(book, context));
    }

    private static String execute(CommandBook book, CommandContext context) {
        String operation = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if (operation.isEmpty()) {
            return book.usage(COMMAND);
        }
        return switch (operation) {
            case "list" -> permitted(book, context, operation) ? list(book, context) : book.text(DENIED);
            case "grant" -> permitted(book, context, operation) ? grant(book, context) : book.text(DENIED);
            case "revoke" -> permitted(book, context, operation) ? revoke(book, context) : book.text(DENIED);
            case "check" -> permitted(book, context, operation) ? check(book, context) : book.text(DENIED);
            default -> book.usage(COMMAND);
        };
    }

    private static boolean permitted(CommandBook book, CommandContext context, String operation) {
        return book.allowed(context, OPERATION_PREFIX + operation);
    }

    private static String list(CommandBook book, CommandContext context) {
        if (context.length() != 2) {
            return book.usage(COMMAND);
        }
        String account = context.getString(1, "").strip();
        if (!validAccount(account)) {
            return book.text(MSG_ACCOUNT_INVALID, account);
        }
        List<PlayerPermission> entries = PermissionsManager.getPlayerPermissionEntries(account).stream()
                .sorted(Comparator.comparing(PlayerPermission::node))
                .toList();
        if (entries.isEmpty()) {
            return book.text(MSG_LIST_EMPTY, account);
        }

        StringBuilder reply = new StringBuilder(book.text(MSG_LIST_HEADER, account, entries.size()));
        for (PlayerPermission entry : entries) {
            reply.append('\n').append(entry.isTemporary()
                    ? book.text(MSG_LIST_ENTRY, entry.node(), format(entry.expiration()))
                    : book.text(MSG_LIST_ENTRY_PERMANENT, entry.node()));
        }
        return reply.toString();
    }

    private static String grant(CommandBook book, CommandContext context) {
        if (context.length() < 3 || context.length() > 4) {
            return book.usage(COMMAND);
        }
        String account = context.getString(1, "").strip();
        String node = context.getString(2, "").strip().toLowerCase(Locale.ROOT);
        if (!validAccount(account)) {
            return book.text(MSG_ACCOUNT_INVALID, account);
        }
        if (!validNode(node)) {
            return book.text(MSG_NODE_INVALID, node);
        }

        Instant expiration = null;
        if (context.length() == 4) {
            String rawDuration = context.getString(3, "").strip();
            Optional<Duration> duration = AccessDuration.parse(rawDuration);
            if (duration.isEmpty()) {
                return book.text(MSG_DURATION_INVALID, rawDuration);
            }
            try {
                expiration = Instant.now().plus(duration.get());
            } catch (DateTimeException | ArithmeticException ex) {
                LOGGER.debug("Duration '{}' is outside the representable calendar range", rawDuration, ex);
                return book.text(MSG_DURATION_INVALID, rawDuration);
            }
        }

        if (!PermissionsManager.grantPermissionToPlayer(account, node, expiration)) {
            LOGGER.warn("Could not grant permission '{}' to '{}'", node, account);
            return book.text(FAILED);
        }
        return expiration == null
                ? book.text(MSG_GRANT_PERMANENT, account, node)
                : book.text(MSG_GRANT_TEMPORARY, account, node, format(expiration));
    }

    private static String revoke(CommandBook book, CommandContext context) {
        if (context.length() != 3) {
            return book.usage(COMMAND);
        }
        String account = context.getString(1, "").strip();
        String node = context.getString(2, "").strip().toLowerCase(Locale.ROOT);
        if (!validAccount(account)) {
            return book.text(MSG_ACCOUNT_INVALID, account);
        }
        if (!validNode(node)) {
            return book.text(MSG_NODE_INVALID, node);
        }

        if (!PermissionsManager.revokePermissionFromPlayer(account, node)) {
            return book.text(MSG_REVOKE_NONE, account, node);
        }
        return book.text(MSG_REVOKE_SUCCESS, account, node);
    }

    private static String check(CommandBook book, CommandContext context) {
        if (context.length() != 3) {
            return book.usage(COMMAND);
        }
        String account = context.getString(1, "").strip();
        String node = context.getString(2, "").strip().toLowerCase(Locale.ROOT);
        if (!validAccount(account)) {
            return book.text(MSG_ACCOUNT_INVALID, account);
        }
        if (!validNode(node)) {
            return book.text(MSG_NODE_INVALID, node);
        }

        IsoPlayer player = Accounts.online(account).orElse(null);
        if (player == null) {
            return book.text(NOT_FOUND, account);
        }
        return PermissionsManager.hasPermission(player, node)
                ? book.text(MSG_CHECK_ALLOWED, player.getUsername(), node)
                : book.text(MSG_CHECK_DENIED, player.getUsername(), node);
    }

    private static String format(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }

    private static boolean validAccount(String account) {
        if (account == null || account.isEmpty() || account.length() > MAX_ACCOUNT_LENGTH) {
            return false;
        }
        for (int index = 0; index < account.length(); index++) {
            char current = account.charAt(index);
            if (Character.isISOControl(current) || current == '<' || current == '>') {
                return false;
            }
        }
        return true;
    }

    private static boolean validNode(String node) {
        return node != null && !node.isEmpty() && node.length() <= MAX_NODE_LENGTH
                && NODE_PATTERN.matcher(node).matches();
    }
}
