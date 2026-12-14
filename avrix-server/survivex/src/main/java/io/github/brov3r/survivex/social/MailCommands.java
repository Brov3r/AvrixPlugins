package io.github.brov3r.survivex.social;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.moderation.Restrictions;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Registers the private personal mailbox and its login notification.
 * <p>
 * Every message belongs to one recipient account and is visible only to that account. Messages are
 * read from SQLite page by page, a recipient may hold at most {@value #MAX_MAILBOX_SIZE} messages,
 * and an offline recipient is accepted only when the game whitelist knows the account.
 */
public final class MailCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(MailCommands.class);

    /**
     * Permission node guarding every mailbox action.
     */
    static final String MAIL_PERMISSION = "survivex.mail";

    /**
     * Command usage shown by argument errors.
     */
    static final String MAIL_USAGE = "/mail [list [page]|read <id>|send <player> <message>|delete <id>]";

    /**
     * Number of messages shown on one mailbox page.
     */
    static final int PAGE_SIZE = 5;

    /**
     * Shortest accepted mail text after trimming.
     */
    static final int MIN_BODY_LENGTH = 1;

    /**
     * Longest accepted mail text after trimming.
     */
    static final int MAX_BODY_LENGTH = 500;

    /**
     * Maximum number of stored messages of one recipient.
     */
    static final int MAX_MAILBOX_SIZE = 100;

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS mail ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
            + "sender TEXT NOT NULL, "
            + "recipient TEXT NOT NULL, "
            + "body TEXT NOT NULL, "
            + "sent_at INTEGER NOT NULL, "
            + "read INTEGER NOT NULL DEFAULT 0)";
    private static final String CREATE_RECIPIENT_INDEX =
            "CREATE INDEX IF NOT EXISTS mail_recipient_idx ON mail(recipient, id DESC)";
    private static final String CREATE_UNREAD_INDEX =
            "CREATE INDEX IF NOT EXISTS mail_unread_idx ON mail(recipient, read)";
    private static final String SELECT_COLUMNS = "id, sender, recipient, body, sent_at, read";
    private static final String INSERT_MAIL =
            "INSERT INTO mail (sender, recipient, body, sent_at, read) VALUES (?, ?, ?, ?, 0)";
    private static final String LAST_INSERT_ID = "SELECT last_insert_rowid()";
    private static final String COUNT_RECIPIENT = "SELECT COUNT(*) FROM mail WHERE recipient = ?";
    private static final String COUNT_UNREAD = "SELECT COUNT(*) FROM mail WHERE recipient = ? AND read = 0";
    private static final String SELECT_PAGE = "SELECT " + SELECT_COLUMNS
            + " FROM mail WHERE recipient = ? ORDER BY id DESC LIMIT ? OFFSET ?";
    private static final String SELECT_BY_ID =
            "SELECT " + SELECT_COLUMNS + " FROM mail WHERE id = ? AND recipient = ?";
    private static final String MARK_READ = "UPDATE mail SET read = 1 WHERE id = ? AND recipient = ?";
    private static final String DELETE_MAIL = "DELETE FROM mail WHERE id = ? AND recipient = ?";
    // Exact BINARY match uses the unique username index; NOCASE is only a fallback.
    private static final String WHITELIST_EXISTS =
            "SELECT 1 FROM whitelist WHERE world = ? AND username = ? "
                    + "UNION ALL SELECT 1 FROM whitelist WHERE world = ? AND username = ? COLLATE NOCASE "
                    + "LIMIT 1";

    private final CommandBook book;
    private final SqliteDatabase database;

    /**
     * Creates the mailbox command state for one command book.
     *
     * @param book     command book that owns messages and command registration
     * @param database open database that stores the mailbox
     */
    private MailCommands(final CommandBook book, final SqliteDatabase database) {
        this.book = book;
        this.database = database;
    }

    /**
     * Adds the {@code /mail} command and the login notification to the command book.
     * <p>
     * Registration creates the mailbox table and indexes and installs the connection listener. It
     * does not query the game whitelist, so it can run during server startup.
     *
     * @param book     command book that owns registration, messages and permissions
     * @param database open database that stores the mailbox
     * @throws NullPointerException  if {@code book} or {@code database} is {@code null}
     * @throws IllegalStateException if the mailbox schema cannot be created
     */
    public static void register(final CommandBook book, final SqliteDatabase database) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(database, "Mail database cannot be null");
        initialize(database);

        MailCommands commands = new MailCommands(book, database);
        book.messages(defaultMessages());
        book.add("mail", "inbox", MAIL_USAGE, MAIL_PERMISSION, 0, commands::mail);
        if (book.owner() != null) {
            EventManager.register(book.owner(), commands);
        }
    }

    /**
     * Creates the mailbox table and its indexes when they do not exist yet.
     *
     * @param database database to prepare
     * @throws NullPointerException if {@code database} is {@code null}
     */
    static void initialize(final SqliteDatabase database) {
        Objects.requireNonNull(database, "Mail database cannot be null");
        database.execute(CREATE_TABLE);
        database.execute(CREATE_RECIPIENT_INDEX);
        database.execute(CREATE_UNREAD_INDEX);
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("mail-usage", "Usage: {0}");
        messages.put("mail-empty", "Your mailbox is empty.");
        messages.put("mail-page-invalid", "Page must be a positive whole number.");
        messages.put("mail-page-empty", "Page {0} has no mail.");
        messages.put("mail-list-header", "Your mail (page {0}):");
        messages.put("mail-list-entry", "#{0} [{1}] from {2}");
        messages.put("mail-list-more", "More mail is available on page {0}.");
        messages.put("mail-status-unread", "unread");
        messages.put("mail-status-read", "read");
        messages.put("mail-id-invalid", "Mail ID must be a positive number.");
        messages.put("mail-not-found", "Mail #{0} was not found in your mailbox.");
        messages.put("mail-read", "Mail #{0} from {1}: {2}");
        messages.put("mail-deleted", "Mail #{0} deleted.");
        messages.put("mail-send-invalid",
                "Mail text must be between {0} and {1} characters after trimming.");
        messages.put("mail-send-sent", "Mail sent to {0}.");
        messages.put("mail-limit", "The mailbox of {0} is full ({1} messages).");
        messages.put("mail-gagged", "You cannot send mail while you are gagged.");
        messages.put("mail-notify", "New mail #{0} from {1}. Use /mail read {0} to read it.");
        messages.put("mail-unread", "You have {0} unread mail message(s). Use /mail to read them.");
        return messages;
    }

    private String mail(final CommandContext context) {
        if (context.player() == null) {
            return book.text("player-only");
        }
        if (context.length() == 0) {
            return list(context, 1);
        }

        String action = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if ("list".equals(action)) {
            return listAction(context);
        }
        if (context.length() == 2 && "read".equals(action)) {
            return readAction(context, context.getString(1, ""));
        }
        if (context.length() == 2 && "delete".equals(action)) {
            return deleteAction(context, context.getString(1, ""));
        }
        if (context.length() >= 3 && "send".equals(action)) {
            return sendAction(context);
        }
        return book.text("mail-usage", book.syntax("mail"));
    }

    private String listAction(final CommandContext context) {
        if (context.length() == 1) {
            return list(context, 1);
        }
        if (context.length() > 2) {
            return book.text("mail-usage", book.syntax("mail"));
        }
        OptionalInt page = parsePage(context.getString(1, ""));
        if (page.isEmpty()) {
            return book.text("mail-page-invalid");
        }
        return list(context, page.getAsInt());
    }

    private String list(final CommandContext context, final int page) {
        IsoPlayer player = context.player();
        Page result = page(database, player.getUsername(), page);
        if (result.messages().isEmpty()) {
            return page == 1 ? book.text("mail-empty") : book.text("mail-page-empty", page);
        }

        StringBuilder message = new StringBuilder(book.text("mail-list-header", page));
        for (Mail mail : result.messages()) {
            message.append('\n').append(book.text("mail-list-entry", mail.id(), status(mail), mail.sender()));
        }
        if (result.more()) {
            message.append('\n').append(book.text("mail-list-more", page + 1));
        }
        return message.toString();
    }

    private Object status(final Mail mail) {
        return mail.read() ? book.fragment("mail-status-read") : book.fragment("mail-status-unread");
    }

    private String readAction(final CommandContext context, final String rawId) {
        IsoPlayer player = context.player();
        Optional<Long> id = parseId(rawId);
        if (id.isEmpty()) {
            return book.text("mail-id-invalid");
        }

        Optional<Mail> found = read(database, player.getUsername(), id.get());
        if (found.isEmpty()) {
            return book.text("mail-not-found", id.get());
        }
        Mail mail = found.get();
        return book.text("mail-read", mail.id(), mail.sender(), mail.body());
    }

    private String deleteAction(final CommandContext context, final String rawId) {
        IsoPlayer player = context.player();
        Optional<Long> id = parseId(rawId);
        if (id.isEmpty()) {
            return book.text("mail-id-invalid");
        }

        if (!delete(database, player.getUsername(), id.get())) {
            return book.text("mail-not-found", id.get());
        }
        return book.text("mail-deleted", id.get());
    }

    private String sendAction(final CommandContext context) {
        IsoPlayer sender = context.player();
        if (Restrictions.isGagged(sender.getUsername())) {
            return book.text("mail-gagged");
        }

        String requested = context.getString(1, "").strip();
        Optional<String> body = normalizeBody(context.joinArgs(2));
        if (requested.isEmpty() || body.isEmpty()) {
            return body.isEmpty() && !requested.isEmpty()
                    ? book.text("mail-send-invalid", MIN_BODY_LENGTH, MAX_BODY_LENGTH)
                    : book.text("mail-usage", book.syntax("mail"));
        }

        Optional<IsoPlayer> online = Accounts.online(requested);
        if (online.isEmpty() && !whitelisted(requested)) {
            return book.text("not-found", requested);
        }

        String recipient = online.map(IsoPlayer::getUsername).orElse(requested);
        OptionalLong id;
        try {
            id = insert(database, sender.getUsername(), recipient, body.get());
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not store a mail message from '{}' to '{}'", sender.getUsername(), recipient, ex);
            return book.text("failed");
        }
        if (id.isEmpty()) {
            return book.text("mail-limit", recipient, MAX_MAILBOX_SIZE);
        }

        try {
            online.ifPresent(player -> notifyDelivery(player, id.getAsLong(), sender.getUsername()));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not notify '{}' about new mail", recipient, ex);
        }
        return book.text("mail-send-sent", recipient);
    }

    private void notifyDelivery(final IsoPlayer player, final long id, final String sender) {
        if (!canUseMail(player)) {
            return;
        }
        boolean delivered;
        try {
            delivered = ChatOutput.send(player, book.text("mail-notify", id, sender));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not deliver the new-mail notification to '{}'", player.getUsername(), ex);
            delivered = false;
        }
        if (!delivered) {
            scheduleUnreadRetry(player);
        }
    }

    private void sendUnread(final IsoPlayer player, final boolean retry) {
        int unread;
        try {
            unread = unreadCount(database, player.getUsername());
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not count unread mail for '{}'", player.getUsername(), ex);
            return;
        }
        if (unread <= 0) {
            return;
        }

        boolean delivered;
        try {
            delivered = ChatOutput.send(player, book.text("mail-unread", unread));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not report unread mail to '{}'", player.getUsername(), ex);
            delivered = false;
        }
        if (!delivered && !retry) {
            scheduleUnreadRetry(player);
        }
    }

    private void scheduleUnreadRetry(final IsoPlayer player) {
        Object owner = book.owner();
        if (owner == null) {
            return;
        }
        try {
            Scheduler.get().runLaterOnTick(owner, Duration.ofSeconds(2), () -> retryUnread(player));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not schedule the unread mail reminder for '{}'", player.getUsername(), ex);
        }
    }

    private void retryUnread(final IsoPlayer player) {
        String username = player.getUsername();
        if (Accounts.online(username).orElse(null) != player || !canUseMail(player)) {
            return;
        }
        sendUnread(player, true);
    }

    private boolean canUseMail(final IsoPlayer player) {
        return player != null && PlayerLookupUtils.getConnection(player)
                .filter(connection -> canUseMail(player, connection))
                .isPresent();
    }

    private boolean canUseMail(final IsoPlayer player, final UdpConnection connection) {
        if (player == null || connection == null) {
            return false;
        }
        CommandDescriptor descriptor = CommandManager.getDescriptor("mail");
        return Boolean.TRUE.equals(book.root().node("commands", "mail", "enabled").raw())
                && descriptor != null
                && CommandManager.canExecute(descriptor, CommandSource.player(connection, player));
    }

    private static boolean whitelisted(final String username) {
        return Databases.game().exists(WHITELIST_EXISTS, Core.gameSaveWorld(), username,
                Core.gameSaveWorld(), username);
    }

    /**
     * Stores one message unless the recipient already holds the maximum number of messages.
     * <p>
     * The count and the insert run in one transaction, so concurrent senders cannot exceed the
     * mailbox limit.
     *
     * @param database  database that stores the mailbox
     * @param sender    account name of the sender
     * @param recipient account name of the recipient
     * @param body      message text, trimmed and length-checked
     * @return identifier of the stored message, or empty when the mailbox is full
     * @throws NullPointerException     if {@code database} is {@code null}
     * @throws IllegalArgumentException if the sender, recipient or body is invalid
     * @throws IllegalStateException    if the insert produces no identifier
     */
    static OptionalLong insert(final SqliteDatabase database, final String sender, final String recipient,
                               final String body) {
        Objects.requireNonNull(database, "Mail database cannot be null");
        String cleanSender = requireName(sender, "Mail sender");
        String cleanRecipient = requireName(recipient, "Mail recipient");
        String recipientKey = Accounts.key(cleanRecipient);
        String cleanBody = normalizeBody(body)
                .orElseThrow(() -> new IllegalArgumentException("Mail text has an invalid length"));
        long sentAt = System.currentTimeMillis();

        return database.inTransaction(session -> {
            int stored = session.queryValue(COUNT_RECIPIENT, Integer.class, recipientKey).orElse(0);
            if (stored >= MAX_MAILBOX_SIZE) {
                return OptionalLong.empty();
            }
            int inserted = session.execute(INSERT_MAIL, cleanSender, recipientKey, cleanBody, sentAt);
            if (inserted != 1) {
                throw new IllegalStateException("Mail insert affected " + inserted + " rows instead of one");
            }
            long id = session.queryValue(LAST_INSERT_ID, Long.class)
                    .orElseThrow(() -> new IllegalStateException("Mail insert produced no identifier"));
            return OptionalLong.of(id);
        });
    }

    /**
     * Reads one page of a mailbox without loading the whole mailbox.
     *
     * @param database database that stores the mailbox
     * @param username account name of the mailbox owner
     * @param page     one-based page number
     * @return at most {@value #PAGE_SIZE} messages and whether another page follows
     * @throws NullPointerException     if {@code database} is {@code null}
     * @throws IllegalArgumentException if {@code page} is below one
     */
    static Page page(final SqliteDatabase database, final String username, final int page) {
        Objects.requireNonNull(database, "Mail database cannot be null");
        if (page < 1) {
            throw new IllegalArgumentException("Mail page must be positive");
        }
        String recipient = Accounts.key(username);
        if (recipient == null) {
            return new Page(List.of(), false);
        }

        long offset = (long) (page - 1) * PAGE_SIZE;
        List<Mail> rows = database.query(SELECT_PAGE, MailCommands::mapRow,
                recipient, PAGE_SIZE + 1, offset);
        boolean more = rows.size() > PAGE_SIZE;
        return new Page(List.copyOf(rows.subList(0, Math.min(rows.size(), PAGE_SIZE))), more);
    }

    /**
     * Returns one message of the mailbox owner and marks it as read.
     *
     * @param database database that stores the mailbox
     * @param username account name of the mailbox owner
     * @param id       positive message identifier
     * @return the message owned by this account, or empty when it does not exist
     * @throws NullPointerException if {@code database} is {@code null}
     */
    static Optional<Mail> read(final SqliteDatabase database, final String username, final long id) {
        Objects.requireNonNull(database, "Mail database cannot be null");
        String recipient = Accounts.key(username);
        if (recipient == null || id <= 0L) {
            return Optional.empty();
        }

        return database.inTransaction(session -> {
            Optional<Mail> found = session.queryOne(SELECT_BY_ID, MailCommands::mapRow, id, recipient);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            Mail mail = found.get();
            if (mail.read()) {
                return Optional.of(mail);
            }
            session.execute(MARK_READ, id, recipient);
            return Optional.of(new Mail(mail.id(), mail.sender(), mail.recipient(), mail.body(),
                    mail.sentAt(), true));
        });
    }

    /**
     * Deletes one message of the mailbox owner.
     *
     * @param database database that stores the mailbox
     * @param username account name of the mailbox owner
     * @param id       positive message identifier
     * @return {@code true} when a message of this owner was deleted
     * @throws NullPointerException if {@code database} is {@code null}
     */
    static boolean delete(final SqliteDatabase database, final String username, final long id) {
        Objects.requireNonNull(database, "Mail database cannot be null");
        String recipient = Accounts.key(username);
        if (recipient == null || id <= 0L) {
            return false;
        }
        return database.execute(DELETE_MAIL, id, recipient) > 0;
    }

    /**
     * Counts unread messages of one mailbox owner.
     *
     * @param database database that stores the mailbox
     * @param username account name of the mailbox owner
     * @return number of unread messages, or zero for a blank account name
     * @throws NullPointerException if {@code database} is {@code null}
     */
    static int unreadCount(final SqliteDatabase database, final String username) {
        Objects.requireNonNull(database, "Mail database cannot be null");
        String recipient = Accounts.key(username);
        return recipient == null ? 0 : database.queryValue(COUNT_UNREAD, Integer.class, recipient).orElse(0);
    }

    /**
     * Trims mail text and checks its length.
     *
     * @param raw raw mail text, may be {@code null}
     * @return trimmed text, or empty when it is outside the accepted range
     */
    static Optional<String> normalizeBody(final String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String body = raw.strip();
        if (body.length() < MIN_BODY_LENGTH || body.length() > MAX_BODY_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(body);
    }

    /**
     * Parses a strict one-based page number.
     *
     * @param raw raw page argument, may be {@code null}
     * @return parsed page, or empty for anything that is not a positive whole number
     */
    static OptionalInt parsePage(final String raw) {
        if (raw == null || raw.isEmpty() || !isAsciiNumber(raw)) {
            return OptionalInt.empty();
        }
        try {
            int page = Integer.parseInt(raw);
            return page >= 1 ? OptionalInt.of(page) : OptionalInt.empty();
        } catch (NumberFormatException overflow) {
            return OptionalInt.empty();
        }
    }

    private static Optional<Long> parseId(final String raw) {
        if (raw == null || raw.isEmpty() || !isAsciiNumber(raw)) {
            return Optional.empty();
        }
        try {
            long id = Long.parseLong(raw);
            return id > 0L ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException overflow) {
            return Optional.empty();
        }
    }

    private static boolean isAsciiNumber(final String value) {
        return value.chars().allMatch(character -> character >= '0' && character <= '9');
    }

    private static Mail mapRow(final ResultSet row) throws SQLException {
        return new Mail(
                row.getLong("id"),
                row.getString("sender"),
                row.getString("recipient"),
                row.getString("body"),
                row.getLong("sent_at"),
                row.getInt("read") != 0
        );
    }

    private static String requireName(final String value, final String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " cannot be blank");
        }
        return value.strip();
    }

    /**
     * Sends the unread summary when the enabled command is available to a connecting player.
     *
     * @param player     player that finished connecting
     * @param connection connection that owns the player slot
     */
    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    private void onPlayerConnected(final IsoPlayer player, final UdpConnection connection) {
        if (!canUseMail(player, connection)) {
            return;
        }
        sendUnread(player, false);
    }

    /**
     * One stored mailbox message.
     *
     * @param id        message identifier
     * @param sender    account name of the sender
     * @param recipient normalized account key of the recipient
     * @param body      message text
     * @param sentAt    send time in epoch milliseconds
     * @param read      {@code true} when the recipient already read the message
     */
    record Mail(long id, String sender, String recipient, String body, long sentAt, boolean read) {
    }

    /**
     * One page of a mailbox.
     *
     * @param messages messages on this page, at most {@value #PAGE_SIZE}
     * @param more     {@code true} when another page follows
     */
    record Page(List<Mail> messages, boolean more) {
    }
}
