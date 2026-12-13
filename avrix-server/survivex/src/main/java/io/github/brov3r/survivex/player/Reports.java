package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Handles player complaints and stores them in the private server report database.
 * <p>
 * Reports receive sequential identifiers and are inserted in one transaction. Access to the report
 * browser is controlled by the configured {@code commands.reports.permission}; new complaint
 * notifications use the same configured permission and are skipped when that command is disabled
 * or public.
 */
final class Reports {

    private static final Logger LOGGER = LoggerFactory.getLogger(Reports.class);

    private static final String REPORT_PERMISSION = "survivex.report";
    private static final String REPORTS_PERMISSION = "survivex.reports";
    private static final int REPORT_COOLDOWN_SECONDS = 30;
    private static final int MAX_LISTED_REPORTS = 10;

    private static final String ID = "id";
    private static final String TIMESTAMP = "timestamp";
    private static final String AUTHOR = "author";
    private static final String TARGET = "target";
    private static final String REASON = "reason";
    private static final String CLOSED = "closed";
    private static final String CLOSED_BY = "closed_by";
    private static final String CLOSED_AT = "closed_at";

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS reports ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
            + "timestamp INTEGER NOT NULL, "
            + "author TEXT NOT NULL, "
            + "target TEXT NOT NULL, "
            + "reason TEXT NOT NULL, "
            + "closed INTEGER NOT NULL DEFAULT 0, "
            + "closed_by TEXT NOT NULL DEFAULT '', "
            + "closed_at INTEGER NOT NULL DEFAULT 0)";
    private static final String CREATE_INDEX =
            "CREATE INDEX IF NOT EXISTS reports_open_idx ON reports(closed, id DESC)";
    private static final String SELECT_COLUMNS =
            "id, timestamp, author, target, reason, closed, closed_by, closed_at";
    private static final String INSERT_REPORT = "INSERT INTO reports "
            + "(timestamp, author, target, reason, closed, closed_by, closed_at) VALUES (?, ?, ?, ?, 0, '', 0)";
    private static final String LAST_INSERT_ID = "SELECT last_insert_rowid()";
    private static final String SELECT_ALL = "SELECT " + SELECT_COLUMNS + " FROM reports ORDER BY id";
    private static final String SELECT_BY_ID = "SELECT " + SELECT_COLUMNS + " FROM reports WHERE id = ?";
    private static final String COUNT_OPEN = "SELECT COUNT(*) FROM reports WHERE closed = 0";
    private static final String SELECT_OPEN = "SELECT " + SELECT_COLUMNS
            + " FROM reports WHERE closed = 0 ORDER BY id DESC LIMIT ?";
    private static final String CLOSE_REPORT = "UPDATE reports SET closed = 1, closed_by = ?, closed_at = ? "
            + "WHERE id = ? AND closed = 0";

    static final int MIN_REASON_LENGTH = 1;
    static final int MAX_REASON_LENGTH = 500;

    /**
     * Prevents instantiation of the report command registration helper.
     *
     * @throws UnsupportedOperationException always
     */
    private Reports() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Adds the player report commands to the command book.
     *
     * @param book    command book that owns registration, messages and permissions
     * @param reports open database used as the private report store
     * @throws NullPointerException if {@code book} or {@code reports} is {@code null}
     */
    static void register(CommandBook book, SqliteDatabase reports) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(reports, "Report database cannot be null");
        initialize(reports);

        book.messages(defaultMessages());
        book.add("report", "complaint", "report <user> <reason>", REPORT_PERMISSION,
                REPORT_COOLDOWN_SECONDS, context -> submit(book, reports, context));
        book.add("reports", "complaints", "reports [list|show <id>|close <id>]", REPORTS_PERMISSION, 0,
                context -> manage(book, reports, context));
    }

    /**
     * Creates the report table and its open-report index when they do not exist yet.
     *
     * @param database report database to prepare
     * @throws NullPointerException if {@code database} is {@code null}
     */
    static void initialize(SqliteDatabase database) {
        Objects.requireNonNull(database, "Report database cannot be null");
        database.execute(CREATE_TABLE);
        database.execute(CREATE_INDEX);
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("info-report-usage", "Usage: /{0}");
        messages.put("info-report-invalid-reason",
                "Report reason must be between {0} and {1} characters after trimming.");
        messages.put("info-report-created", "Report #{0} submitted. Staff will review it.");
        messages.put("info-report-notify", "New report #{0} from {1} about {2}: {3}");
        messages.put("info-reports-usage", "Usage: /{0}");
        messages.put("info-reports-empty", "There are no open reports.");
        messages.put("info-reports-header", "Open reports ({0}):");
        messages.put("info-reports-entry", "#{0} [{1}] {2} -> {3}: {4}");
        messages.put("info-reports-truncated", "Only the latest {0} open reports are shown.");
        messages.put("info-reports-show", "#{0} [{1}] {2} -> {3} | created {4} | reason: {5}");
        messages.put("info-reports-show-closed", "Closed by {0} at {1}.");
        messages.put("info-reports-invalid-id", "Report ID must be a positive number.");
        messages.put("info-reports-not-found", "Report #{0} was not found.");
        messages.put("info-reports-closed", "Report #{0} closed.");
        messages.put("info-reports-already-closed", "Report #{0} is already closed.");
        messages.put("info-reports-status-open", "open");
        messages.put("info-reports-status-closed", "closed");
        return messages;
    }

    private static String submit(CommandBook book, SqliteDatabase database, CommandContext context) {
        if (context.length() < 2) {
            return book.text("info-report-usage", book.syntax("report"));
        }
        String rejection = requirePlayer(book, context);
        if (rejection != null) {
            return rejection;
        }

        IsoPlayer author = context.player();
        String username = context.getString(0, "").strip();
        Optional<IsoPlayer> foundTarget = Accounts.online(username);
        if (foundTarget.isEmpty()) {
            return book.text("not-found", username);
        }

        Optional<String> reason = normalizeReason(context.joinArgs(1));
        if (reason.isEmpty()) {
            return book.text("info-report-invalid-reason", MIN_REASON_LENGTH, MAX_REASON_LENGTH);
        }

        IsoPlayer target = foundTarget.get();
        long id;
        try {
            id = append(database, author.getUsername(), target.getUsername(), reason.get());
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to store a report from {} about {}", author.getUsername(),
                    target.getUsername(), ex);
            return book.text("failed");
        }

        String notification = book.text("info-report-notify", id, author.getUsername(),
                target.getUsername(), reason.get());
        notifyStaff(book, notification);
        return book.text("info-report-created", id);
    }

    private static String manage(CommandBook book, SqliteDatabase database, CommandContext context) {
        if (context.length() > 2) {
            return book.text("info-reports-usage", book.syntax("reports"));
        }

        String action = context.getString(0, "list").strip().toLowerCase(Locale.ROOT);
        if (context.length() == 0
                || (context.length() == 1 && (action.isEmpty() || "list".equals(action)))) {
            return list(book, database);
        }
        if (context.length() == 2 && "show".equals(action)) {
            return show(book, database, context);
        }
        if (context.length() == 2 && "close".equals(action)) {
            return close(book, database, context);
        }
        return book.text("info-reports-usage", book.syntax("reports"));
    }

    private static String list(CommandBook book, SqliteDatabase database) {
        int open = openCount(database);
        if (open == 0) {
            return book.text("info-reports-empty");
        }

        List<Report> latest = database.query(SELECT_OPEN, Reports::mapRow, MAX_LISTED_REPORTS);
        StringBuilder result = new StringBuilder(book.text("info-reports-header", open));
        for (Report report : latest) {
            result.append('\n').append(book.text("info-reports-entry", report.id(), status(book, report),
                    report.author(), report.target(), report.reason()));
        }
        if (open > latest.size()) {
            result.append('\n').append(book.text("info-reports-truncated", MAX_LISTED_REPORTS));
        }
        return result.toString();
    }

    private static String show(CommandBook book, SqliteDatabase database, CommandContext context) {
        if (context.length() != 2) {
            return book.text("info-reports-usage", book.syntax("reports"));
        }

        Optional<Long> parsedId = parseId(context.getString(1, ""));
        if (parsedId.isEmpty()) {
            return book.text("info-reports-invalid-id");
        }

        long id = parsedId.get();
        Optional<Report> found = find(database, id);
        if (found.isEmpty()) {
            return book.text("info-reports-not-found", id);
        }

        Report report = found.get();
        String details = book.text("info-reports-show", report.id(), status(book, report),
                report.author(), report.target(), Instant.ofEpochMilli(report.timestamp()), report.reason());
        if (!report.closed()) {
            return details;
        }
        return details + '\n' + book.text("info-reports-show-closed", report.closedBy(),
                Instant.ofEpochMilli(report.closedAt()));
    }

    private static String close(CommandBook book, SqliteDatabase database, CommandContext context) {
        if (context.length() != 2) {
            return book.text("info-reports-usage", book.syntax("reports"));
        }

        Optional<Long> parsedId = parseId(context.getString(1, ""));
        if (parsedId.isEmpty()) {
            return book.text("info-reports-invalid-id");
        }

        long id = parsedId.get();
        boolean closed;
        try {
            closed = close(database, id, context.senderName());
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to close report #{}", id, ex);
            return book.text("failed");
        }

        if (!closed) {
            return find(database, id).isEmpty()
                    ? book.text("info-reports-not-found", id)
                    : book.text("info-reports-already-closed", id);
        }
        return book.text("info-reports-closed", id);
    }

    private static int openCount(SqliteDatabase database) {
        return database.queryValue(COUNT_OPEN, Integer.class).orElse(0);
    }

    private static void notifyStaff(CommandBook book, String notification) {
        configuredStaffPermission(book).ifPresent(permission ->
                PlayerLookupUtils.getPlayersWithPermission(permission)
                        .forEach(staff -> ChatOutput.send(staff, notification)));
    }

    private static Optional<String> configuredStaffPermission(CommandBook book) {
        Object enabled = book.root().node("commands", "reports", "enabled").raw();
        if (enabled != null && !Boolean.TRUE.equals(enabled)) {
            return Optional.empty();
        }

        Object permission = book.root().node("commands", "reports", "permission").raw();
        if (!(permission instanceof String value) || value.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(value.strip());
    }

    private static String requirePlayer(CommandBook book, CommandContext context) {
        return context.player() == null ? book.text("player-only") : null;
    }

    private static Object status(CommandBook book, Report report) {
        return report.closed()
                ? book.fragment("info-reports-status-closed")
                : book.fragment("info-reports-status-open");
    }

    private static Optional<Long> parseId(String raw) {
        try {
            long id = Long.parseLong(raw.strip());
            return id > 0L ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException _) {
            return Optional.empty();
        }
    }

    static Optional<String> normalizeReason(String reason) {
        if (reason == null) {
            return Optional.empty();
        }
        String trimmed = reason.strip();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(trimmed);
    }

    static long append(SqliteDatabase database, String author, String target, String reason) {
        Objects.requireNonNull(database, "Report database cannot be null");
        String cleanAuthor = requireName(author, "Report author");
        String cleanTarget = requireName(target, "Report target");
        String cleanReason = normalizeReason(reason)
                .orElseThrow(() -> new IllegalArgumentException("Report reason has an invalid length"));
        long timestamp = System.currentTimeMillis();

        return database.inTransaction(session -> {
            int inserted = session.execute(INSERT_REPORT, timestamp, cleanAuthor, cleanTarget, cleanReason);
            if (inserted != 1) {
                throw new IllegalStateException("Report insert affected " + inserted + " rows instead of one");
            }
            return session.queryValue(LAST_INSERT_ID, Long.class)
                    .orElseThrow(() -> new IllegalStateException("Report insert produced no identifier"));
        });
    }

    static List<Report> readAll(SqliteDatabase database) {
        Objects.requireNonNull(database, "Report database cannot be null");
        return database.query(SELECT_ALL, Reports::mapRow);
    }

    static Optional<Report> find(SqliteDatabase database, long id) {
        Objects.requireNonNull(database, "Report database cannot be null");
        if (id <= 0L) {
            return Optional.empty();
        }
        return database.queryOne(SELECT_BY_ID, Reports::mapRow, id);
    }

    static boolean close(SqliteDatabase database, long id, String closer) {
        Objects.requireNonNull(database, "Report database cannot be null");
        if (id <= 0L) {
            return false;
        }

        String cleanCloser = closer == null || closer.isBlank() ? "server" : closer.strip();
        long closedAt = System.currentTimeMillis();
        return database.execute(CLOSE_REPORT, cleanCloser, closedAt, id) > 0;
    }

    private static Report mapRow(ResultSet row) throws SQLException {
        return new Report(
                row.getLong(ID),
                row.getLong(TIMESTAMP),
                row.getString(AUTHOR),
                row.getString(TARGET),
                row.getString(REASON),
                row.getInt(CLOSED) != 0,
                row.getString(CLOSED_BY),
                row.getLong(CLOSED_AT)
        );
    }

    private static String requireName(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " cannot be blank");
        }
        return value.strip();
    }

    /**
     * Immutable snapshot of a stored player report.
     *
     * @param id        sequential report identifier
     * @param timestamp creation time in epoch milliseconds
     * @param author    username of the reporting player
     * @param target    username of the reported player
     * @param reason    trimmed complaint text
     * @param closed    whether staff has closed the report
     * @param closedBy  username that closed the report, or an empty string
     * @param closedAt  close time in epoch milliseconds, or {@code 0}
     */
    record Report(
            long id,
            long timestamp,
            String author,
            String target,
            String reason,
            boolean closed,
            String closedBy,
            long closedAt
    ) {
    }
}
