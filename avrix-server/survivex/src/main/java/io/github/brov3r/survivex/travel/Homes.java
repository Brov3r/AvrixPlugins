package io.github.brov3r.survivex.travel;

import com.avrix.api.database.SqlSession;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.player.Accounts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Stores the optional named homes of a player next to the legacy single home row.
 * <p>
 * The default home keeps using the {@code home} rows of the {@code places} table, so homes saved
 * by older plugin versions stay readable without a migration. Additional homes live in the
 * {@code homes} table and are matched ignoring ASCII case. The total limit is checked and applied
 * inside one transaction, which prevents a concurrent claim from exceeding the configured limit.
 */
final class Homes {

    /**
     * Name of the home used when a command carries no explicit name.
     */
    static final String DEFAULT_HOME = "home";

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS homes("
            + "owner TEXT NOT NULL, name TEXT NOT NULL, x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, "
            + "PRIMARY KEY(owner,name))";
    private static final String SELECT_POINT = "SELECT x, y, z FROM homes WHERE owner = ? AND name = ?";
    private static final String COUNT_NAMED = "SELECT COUNT(*) FROM homes WHERE owner = ? AND name <> ?";
    private static final String DELETE_HOME = "DELETE FROM homes WHERE owner = ? AND name = ?";
    private static final String UPSERT = "INSERT INTO homes(owner, name, x, y, z) VALUES(?, ?, ?, ?, ?) "
            + "ON CONFLICT(owner, name) DO UPDATE SET x = excluded.x, y = excluded.y, z = excluded.z";

    /**
     * Outcome of renaming a stored home.
     */
    enum RenameResult {

        /**
         * The home was renamed or already carried the requested name.
         */
        RENAMED,

        /**
         * The account has no home with the requested source name.
         */
        NOT_FOUND,

        /**
         * The requested target name is already used by another home of the account.
         */
        CONFLICT
    }

    private final SqliteDatabase database;
    private final Places places;

    /**
     * Creates the store and makes sure the additional homes table exists.
     *
     * @param places travel store that owns the legacy default home rows
     * @throws NullPointerException if {@code places} is {@code null}
     */
    Homes(Places places) {
        this.places = Objects.requireNonNull(places, "Travel store cannot be null");
        this.database = places.database();
        database.execute(CREATE_TABLE);
    }

    /**
     * Returns every home name of a player, default home first.
     *
     * @param username account name of the player
     * @return home names in display order, empty when the name is blank or no home is stored
     */
    List<String> names(String username) {
        String owner = Accounts.key(username);
        if (owner == null) {
            return List.of();
        }
        List<String> homes = new ArrayList<>();
        if (places.home(owner) != null) {
            homes.add(DEFAULT_HOME);
        }
        List<String> named = database.query("SELECT name FROM homes WHERE owner = ? ORDER BY name",
                row -> row.getString("name"), owner);
        for (String name : named) {
            if (!homes.contains(name)) {
                homes.add(name);
            }
        }
        return List.copyOf(homes);
    }

    /**
     * Resolves one home of a player.
     *
     * @param username account name of the player
     * @param name     requested home name, empty for the default home
     * @return stored home position, or empty when the player or home does not exist
     */
    Optional<Point> find(String username, String name) {
        String owner = Accounts.key(username);
        if (owner == null) {
            return Optional.empty();
        }
        String home = normalize(name);
        if (DEFAULT_HOME.equals(home)) {
            Point legacy = places.home(owner);
            if (legacy != null) {
                return Optional.of(legacy);
            }
        }
        return database.queryOne(SELECT_POINT,
                row -> new Point(row.getFloat("x"), row.getFloat("y"), row.getFloat("z")), owner, home);
    }

    /**
     * Returns the number of stored homes of a player, including the legacy default home.
     *
     * @param username account name of the player
     * @return stored home count, zero when the name is blank
     */
    int count(String username) {
        String owner = Accounts.key(username);
        if (owner == null) {
            return 0;
        }
        int named = database.queryValue(COUNT_NAMED, Integer.class, owner, DEFAULT_HOME).orElse(0);
        return named + (places.home(owner) == null ? 0 : 1);
    }

    /**
     * Stores a home of a player without exceeding the given total limit.
     * <p>
     * Replacing an existing home is always allowed. The default home is written to the legacy
     * {@code places} row so an existing saved home keeps working after the update.
     *
     * @param username account name of the player
     * @param name     home name, empty for the default home
     * @param point    position to store
     * @param limit    maximum number of homes, values below one are treated as one
     * @return {@code true} if the home was stored, {@code false} when the limit is reached
     */
    boolean set(String username, String name, Point point, int limit) {
        String owner = Accounts.key(username);
        if (owner == null || point == null) {
            return false;
        }
        String home = normalize(name);
        int maximum = Math.max(1, limit);
        return database.inTransaction(session -> {
            boolean exists = (DEFAULT_HOME.equals(home) && places.home(owner) != null)
                    || session.exists(SELECT_POINT, owner, home);
            if (!exists && storedCount(session, owner) >= maximum) {
                return false;
            }
            if (DEFAULT_HOME.equals(home)) {
                places.setHome(owner, point);
                session.execute(DELETE_HOME, owner, home);
            } else {
                session.execute(UPSERT, owner, home, (double) point.x(), (double) point.y(), (double) point.z());
            }
            return true;
        });
    }

    /**
     * Removes one home of a player.
     *
     * @param username account name of the player
     * @param name     home name, empty for the default home
     * @return {@code true} if a stored home was removed
     */
    boolean delete(String username, String name) {
        String owner = Accounts.key(username);
        if (owner == null) {
            return false;
        }
        String home = normalize(name);
        return database.inTransaction(session -> {
            int removed = session.execute(DELETE_HOME, owner, home);
            boolean legacy = DEFAULT_HOME.equals(home) && places.home(owner) != null;
            if (legacy) {
                places.setHome(owner, null);
            }
            return legacy || removed > 0;
        });
    }

    /**
     * Renames one home of a player without overwriting an existing target.
     * <p>
     * The default home is moved between the legacy {@code places} row and the {@code homes} table
     * in the same transaction as every named rename, so an interrupted update cannot create a
     * duplicate or lose the stored position. Renaming a home to its own normalized name succeeds
     * without changing the stored row.
     *
     * @param username account name of the player
     * @param from     current home name, empty for the default home
     * @param to       desired home name, empty for the default home
     * @return rename outcome, {@link RenameResult#NOT_FOUND} for a blank account or missing source
     */
    RenameResult rename(String username, String from, String to) {
        String owner = Accounts.key(username);
        if (owner == null) {
            return RenameResult.NOT_FOUND;
        }
        String source = normalize(from);
        String target = normalize(to);
        return database.inTransaction(session -> {
            Point point = read(session, owner, source);
            if (point == null) {
                return RenameResult.NOT_FOUND;
            }
            if (source.equals(target)) {
                return RenameResult.RENAMED;
            }
            if (read(session, owner, target) != null) {
                return RenameResult.CONFLICT;
            }
            write(session, owner, target, point);
            remove(session, owner, source);
            return RenameResult.RENAMED;
        });
    }

    private Point read(SqlSession session, String owner, String home) {
        if (DEFAULT_HOME.equals(home)) {
            Point legacy = places.home(owner);
            if (legacy != null) {
                return legacy;
            }
        }
        return session.queryOne(SELECT_POINT,
                row -> new Point(row.getFloat("x"), row.getFloat("y"), row.getFloat("z")),
                owner, home).orElse(null);
    }

    private void write(SqlSession session, String owner, String home, Point point) {
        if (DEFAULT_HOME.equals(home)) {
            places.setHome(owner, point);
            session.execute(DELETE_HOME, owner, home);
            return;
        }
        session.execute(UPSERT, owner, home, (double) point.x(), (double) point.y(), (double) point.z());
    }

    private void remove(SqlSession session, String owner, String home) {
        if (DEFAULT_HOME.equals(home)) {
            places.setHome(owner, null);
        }
        session.execute(DELETE_HOME, owner, home);
    }

    private int storedCount(SqlSession session, String owner) {
        int named = session.queryValue(COUNT_NAMED, Integer.class, owner, DEFAULT_HOME).orElse(0);
        return named + (places.home(owner) == null ? 0 : 1);
    }

    private static String normalize(String name) {
        if (name == null) {
            return DEFAULT_HOME;
        }
        String normalized = name.strip().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? DEFAULT_HOME : normalized;
    }
}
