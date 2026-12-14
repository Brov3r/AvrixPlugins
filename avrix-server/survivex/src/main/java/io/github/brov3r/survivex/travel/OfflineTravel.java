package io.github.brov3r.survivex.travel;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.Databases;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Registers and executes the {@code /tpoffline} command.
 * <p>
 * The command reads the last saved position of a character from the vanilla {@code networkPlayers}
 * table of the server player database. Only the position columns are selected, the character blob is
 * never touched and the row is only read. The shared login resolves the main slot
 * ({@code playerIndex = 0}), while a second split-screen slot is addressed by its own
 * {@code splitUsername}. Online players, dead characters, missing rows, corrupted rows and names
 * matching two saved characters are rejected; an accepted position is handed to
 * {@link TravelEngine#move(IsoPlayer, Point, String)} so the regular landing rules apply.
 */
final class OfflineTravel {

    /**
     * SQL that selects the saved position columns of one character in one world.
     * <p>
     * The shared login resolves only the main slot, so a second slot never answers to the account
     * name; every slot can also be addressed by its own {@code splitUsername}. Both comparisons use
     * SQLite {@code NOCASE}, which folds only ASCII letters exactly like
     * {@link Accounts#key(String)}. The {@code valid} flag marks rows whose position columns are
     * missing or not numeric, so such rows are never read as a position.
     */
    static final String SELECT_SAVED = "SELECT x, y, z, isDead, "
            + "CASE WHEN typeof(x) IN ('integer','real') AND typeof(y) IN ('integer','real') "
            + "AND typeof(z) IN ('integer','real') AND typeof(isDead) IN ('integer','real') "
            + "THEN 1 ELSE 0 END AS valid "
            + "FROM networkPlayers WHERE world = ? "
            + "AND ((playerIndex = 0 AND username = ? COLLATE NOCASE) OR splitUsername = ? COLLATE NOCASE) "
            + "LIMIT 2";

    private static final String USAGE = "/tpoffline <player>";
    private static final String PERMISSION = "survivex.tpoffline";

    private final CommandBook book;
    private final TravelEngine engine;

    /**
     * Creates the command handler and registers {@code /tpoffline}.
     * <p>
     * The constructor performs no player or world lookup; the player database and the current world
     * name are resolved only when the command runs.
     *
     * @param book   command registry shared by the plugin
     * @param engine travel engine that performs the validated move
     * @throws NullPointerException if {@code book} or {@code engine} is {@code null}
     */
    OfflineTravel(CommandBook book, TravelEngine engine) {
        this.book = Objects.requireNonNull(book, "book");
        this.engine = Objects.requireNonNull(engine, "engine");
        book.messages(defaults());
        book.add("tpoffline", "tpo", USAGE, PERMISSION, 0, this::command);
    }

    /**
     * Resolves the saved position of an offline player.
     * <p>
     * The shared account name resolves the main slot, while a second split-screen slot is addressed
     * by its own character name. The lookup follows {@link Accounts#key(String)}, so only ASCII
     * letters are matched case-insensitively. A name matching two saved rows in the same world is
     * reported as ambiguous instead of picking one arbitrarily.
     *
     * @param world    save identifier the rows must belong to
     * @param username requested account or split-screen character name
     * @param online   whether the requested name belongs to an online player
     * @param query    saved-position lookup, called once for a valid offline name
     * @return resolution kind together with the stored position, or no position when rejected
     * @throws NullPointerException if {@code query} is {@code null}
     */
    static Resolution resolve(String world, String username, boolean online, SavedPlayerQuery query) {
        Objects.requireNonNull(query, "query");
        String key = Accounts.key(username);
        if (key == null) {
            return new Resolution(Outcome.NOT_FOUND, null);
        }
        if (online) {
            return new Resolution(Outcome.ONLINE, null);
        }

        List<SavedPlayer> rows = query.find(world, key);
        if (rows.isEmpty()) {
            return new Resolution(Outcome.NOT_FOUND, null);
        }
        if (rows.size() > 1) {
            return new Resolution(Outcome.AMBIGUOUS, null);
        }

        SavedPlayer saved = rows.get(0);
        if (!saved.valid() || !Float.isFinite(saved.x()) || !Float.isFinite(saved.y())
                || !Float.isFinite(saved.z())) {
            return new Resolution(Outcome.INVALID, null);
        }
        if (saved.dead()) {
            return new Resolution(Outcome.DEAD, null);
        }
        return new Resolution(Outcome.READY, new Point(saved.x(), saved.y(), saved.z()));
    }

    /**
     * Reads one saved row and flags rows with missing or non-numeric columns as invalid.
     * <p>
     * The {@code valid} flag is read first, so a corrupted column is never parsed as a coordinate and
     * a missing {@code isDead} is never turned into a zero.
     *
     * @param row result-set row selected by {@link #SELECT_SAVED}
     * @return saved position together with its validity flag
     * @throws SQLException if a selected column cannot be read from the database
     */
    static SavedPlayer read(ResultSet row) throws SQLException {
        if (row.getInt("valid") == 0) {
            return new SavedPlayer(0.0f, 0.0f, 0.0f, false, false);
        }
        return new SavedPlayer(row.getFloat("x"), row.getFloat("y"), row.getFloat("z"),
                row.getInt("isDead") != 0, true);
    }

    /**
     * Reads the saved position rows of one account from the vanilla server player database.
     * <p>
     * {@code Databases.players()} and the table are touched only when a command actually runs.
     *
     * @param world save identifier to filter the rows by
     * @param key   ASCII-folded name used for both name columns
     * @return at most two matching rows, which may be empty
     */
    private static List<SavedPlayer> savedPlayers(String world, String key) {
        return Databases.players().query(SELECT_SAVED, OfflineTravel::read, world, key, key);
    }

    /**
     * Handles the offline teleport command for the calling player.
     *
     * @param context command context with exactly one player-name argument
     * @return localized reply for the command caller
     */
    private String command(CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() != 1) {
            return book.usage("tpoffline");
        }

        String name = context.getString(0, "").strip();
        if (name.isEmpty()) {
            return book.usage("tpoffline");
        }

        boolean online = Accounts.online(name).isPresent();
        Resolution resolution = resolve(Core.gameSaveWorld(), name, online, OfflineTravel::savedPlayers);
        return switch (resolution.outcome()) {
            case READY -> engine.move(player, resolution.point(),
                    book.text("landing-target-offline", name));
            case ONLINE -> book.text("tpoffline-online", name);
            case AMBIGUOUS -> book.text("tpoffline-ambiguous", name);
            case DEAD -> book.text("tpoffline-dead", name);
            case INVALID -> book.text("tpoffline-invalid", name);
            case NOT_FOUND -> book.text("not-found", name);
            default -> book.text("failed");
        };
    }

    /**
     * Returns the default messages of the offline teleport command.
     *
     * @return message key to default text mapping
     */
    private static Map<String, String> defaults() {
        return Map.of(
                "tpoffline-online",
                "The player {0} is online; /tpoffline only works for offline players.",
                "tpoffline-ambiguous",
                "Several saved characters match {0}. Use the exact character name.",
                "tpoffline-dead",
                "The character {0} is dead, so there is no saved position to use.",
                "tpoffline-invalid",
                "The saved position of {0} is invalid.",
                "landing-target-offline",
                "Offline player {0}"
        );
    }

    /**
     * Looks up the saved position rows of one character name.
     */
    @FunctionalInterface
    interface SavedPlayerQuery {

        /**
         * Returns every saved row matching the character name.
         *
         * @param world save identifier to filter the rows by
         * @param key   ASCII-folded name used for both name columns
         * @return matching rows, at most two, empty when nothing matches
         */
        List<SavedPlayer> find(String world, String key);
    }

    /**
     * Saved position row read from the vanilla server player database.
     *
     * @param x     saved world X coordinate
     * @param y     saved world Y coordinate
     * @param z     saved world Z level
     * @param dead  whether the character was saved as dead
     * @param valid whether every selected column held a usable numeric value
     */
    record SavedPlayer(float x, float y, float z, boolean dead, boolean valid) {
    }

    /**
     * Kind of result produced by an offline position lookup.
     */
    enum Outcome {
        /**
         * A unique saved position was found and may be used.
         */
        READY,

        /**
         * The requested name belongs to an online player.
         */
        ONLINE,

        /**
         * No saved character matches the requested name in the current world.
         */
        NOT_FOUND,

        /**
         * Two saved characters in the world share the requested character name.
         */
        AMBIGUOUS,

        /**
         * The matching character was saved as dead.
         */
        DEAD,

        /**
         * The saved row is corrupted: a position column is missing or not numeric.
         */
        INVALID
    }

    /**
     * Result of an offline position lookup.
     *
     * @param outcome result kind
     * @param point   saved position for {@link Outcome#READY}, otherwise {@code null}
     */
    record Resolution(Outcome outcome, Point point) {
    }
}
