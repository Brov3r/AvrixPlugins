package io.github.brov3r.survivex.travel;

import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.utils.SafehouseUtils;
import io.github.brov3r.survivex.moderation.Restrictions;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.areas.SafeHouse;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stores the spawn, home, warp and backtrack points of the server.
 * <p>
 * All points are persisted in the plugin SQLite database and survive restarts. The backtrack
 * position is replaced by every observed teleport and by every recorded death. Empty and blank
 * names are treated as unknown, so reading them returns no point and writing them is ignored.
 * Player names follow the account normalization used by the server database, so only ASCII letters
 * are case-insensitive; warp names are matched ignoring case independently.
 */
public final class Places {

    private static final Logger LOGGER = LoggerFactory.getLogger(Places.class);

    private static final String KIND_SPAWN = "spawn";
    private static final String KIND_HOME = "home";
    private static final String KIND_WARP = "warp";
    private static final String KIND_BACK = "back";
    private static final String SPAWN_NAME = "";
    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS places("
            + "kind TEXT NOT NULL, name TEXT NOT NULL,x REAL NOT NULL, y REAL NOT NULL,z REAL NOT NULL, "
            + "PRIMARY KEY(kind,name))";
    private static final String UPSERT = "INSERT INTO places(kind, name, x, y, z) VALUES(?, ?, ?, ?, ?) "
            + "ON CONFLICT(kind, name) DO UPDATE SET x = excluded.x, y = excluded.y, z = excluded.z";
    private static final Set<IsoPlayer> SUPPRESSED = Collections.synchronizedSet(
            Collections.newSetFromMap(new IdentityHashMap<>()));

    private static volatile Places active;

    private final SqliteDatabase database;
    private final Map<String, Point> backCache = new ConcurrentHashMap<>();

    /**
     * Creates a travel store bound to the given SQLite database.
     *
     * @param database open SQLite database owned by the plugin
     * @throws NullPointerException if the database is {@code null}
     */
    public Places(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Travel database cannot be null");
        database.execute(CREATE_TABLE);
    }

    /**
     * Returns the database handle shared by the travel stores.
     *
     * @return open SQLite database owned by the plugin
     */
    SqliteDatabase database() {
        return database;
    }

    /**
     * Activates the store and subscribes it to the spawn and death events.
     *
     * @param owner registration owner used to detach the subscription later
     */
    public void start(Object owner) {
        active = this;
        EventManager.register(owner, this);
    }

    /**
     * Deactivates the store and removes its event subscriptions.
     */
    public void stop() {
        EventManager.unregister(this);
        if (active == this) {
            active = null;
        }
    }

    /**
     * Remembers the current position of a player as the target of a backtrack request.
     * <p>
     * Ignored when no store is active, the player is dead or the player has no username. An
     * origin inside a safehouse the player is not allowed to use is also ignored, so the
     * previously remembered valid point is preserved when the game teleports the player out for
     * trespassing. A move performed by the moderation service and any move of a jailed player are
     * skipped, so a later {@code /back} cannot return a released prisoner into the cell. Failures
     * are logged and never propagated into the game teleport path.
     *
     * @param player player observed before it is teleported
     */
    public static void remember(IsoPlayer player) {
        Places places = active;
        if (places == null || player == null) {
            return;
        }
        try {
            if (Restrictions.isMoving(player) || Restrictions.isJailed(player.getUsername())) {
                return;
            }
            places.rememberOrigin(player, Point.of(player));
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to remember a backtrack point for '{}'", player.getUsername(), exception);
        }
    }

    /**
     * Marks a player whose teleport is already recorded by the travel engine.
     * <p>
     * The mixin hook ignores a marked player, so the engine can write the origin only after its
     * own teleport succeeded.
     *
     * @param player player moved by the travel engine
     */
    static void suppress(IsoPlayer player) {
        if (player != null) {
            SUPPRESSED.add(player);
        }
    }

    /**
     * Clears the suppression of a player moved by the travel engine.
     *
     * @param player player moved by the travel engine
     */
    static void release(IsoPlayer player) {
        if (player != null) {
            SUPPRESSED.remove(player);
        }
    }

    /**
     * Moves a freshly created character to the configured spawn point.
     * <p>
     * The game fires this event for a new character before its profile is saved, therefore the
     * position is stored with the character. A regular join does not fire it, so an existing
     * character keeps the position it was saved with. A stored backtrack point is not cleared,
     * so a player can return to the place of the death that caused the respawn.
     *
     * @param player newly created character
     * @param square spawn square supplied by single-player game code, {@code null} on the server
     */
    @SubscribeEvent("OnNewGame")
    public void onNewGame(IsoPlayer player, IsoGridSquare square) {
        if (player == null) {
            return;
        }
        Point spawn = spawn();
        if (spawn == null) {
            return;
        }
        player.setX(spawn.x());
        player.setY(spawn.y());
        player.setZ(spawn.z());
        LOGGER.debug("Placed new character '{}' at spawn point {}", player.getUsername(), spawn);
    }

    /**
     * Stores the position of a committed death as the backtrack target.
     * <p>
     * The position is stored even when the killer is unknown, so {@code /back} can return a
     * respawned player to the place of death. The death of a jailed player is skipped, because a
     * cell is an artificial position and a released prisoner must not be returned to it.
     *
     * @param victim player character whose death was committed
     * @param killer character supplied by the kill operation, may be {@code null}
     */
    @SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
    private void onPlayerDeathAttributed(IsoPlayer victim, IsoGameCharacter killer) {
        if (victim == null || Restrictions.isJailed(victim.getUsername())) {
            return;
        }
        setBack(victim.getUsername(), Point.of(victim));
    }

    /**
     * Returns the persisted spawn point.
     *
     * @return configured spawn point, or {@code null} if none is stored
     */
    Point spawn() {
        return read(KIND_SPAWN, SPAWN_NAME);
    }

    /**
     * Returns the persisted home point of a player.
     *
     * @param username name of the player, matched ignoring ASCII case
     * @return home point of the player, or {@code null} if none is stored
     */
    Point home(String username) {
        String key = Accounts.key(username);
        return key == null ? null : read(KIND_HOME, key);
    }

    /**
     * Returns the persisted warp point with the given name.
     *
     * @param name warp name, matched ignoring case
     * @return warp point, or {@code null} if none is stored
     */
    Point warp(String name) {
        String key = warpKey(name);
        return key == null ? null : read(KIND_WARP, key);
    }

    /**
     * Returns the position a player teleported from last.
     * <p>
     * The value is persisted and survives restarts. A queued write updates the cached value
     * immediately, so the latest position is returned even before the write commits.
     *
     * @param username name of the player, matched ignoring ASCII case
     * @return remembered position, or {@code null} if no teleport was observed
     */
    Point back(String username) {
        String key = Accounts.key(username);
        if (key == null) {
            return null;
        }
        Point cached = backCache.get(key);
        if (cached != null) {
            return cached;
        }
        Point stored = read(KIND_BACK, key);
        if (stored == null || !finite(stored)) {
            return backCache.get(key);
        }
        backCache.putIfAbsent(key, stored);
        return backCache.getOrDefault(key, stored);
    }

    /**
     * Stores the spawn point, replacing the previous value.
     *
     * @param point point to persist, or {@code null} to remove the stored spawn
     */
    void setSpawn(Point point) {
        write(KIND_SPAWN, SPAWN_NAME, point);
    }

    /**
     * Stores the home point of a player, replacing the previous value.
     * <p>
     * A blank username is ignored.
     *
     * @param username name of the player, stored with ASCII case folded
     * @param point    point to persist, or {@code null} to remove the home of the player
     */
    void setHome(String username, Point point) {
        String key = Accounts.key(username);
        if (key != null) {
            write(KIND_HOME, key, point);
        }
    }

    /**
     * Stores a warp point, replacing the previous value.
     * <p>
     * A blank name is ignored.
     *
     * @param name  warp name, stored ignoring case
     * @param point point to persist, or {@code null} to remove the warp
     */
    void setWarp(String name, Point point) {
        String key = warpKey(name);
        if (key != null) {
            write(KIND_WARP, key, point);
        }
    }

    /**
     * Stores the backtrack point of a player, replacing the previous value.
     * <p>
     * A blank username and a point with non-finite coordinates are ignored. The row is queued
     * for an asynchronous write, so the server tick is not blocked by the database.
     *
     * @param username name of the player, stored with ASCII case folded
     * @param point    point to persist, ignored when {@code null}
     */
    void setBack(String username, Point point) {
        String key = Accounts.key(username);
        if (key != null && finite(point)) {
            writeBack(key, point);
        }
    }

    /**
     * Records the origin of a teleport for a player.
     * <p>
     * Used both by the vanilla teleport hook and by the travel engine. The player must be alive
     * and the origin must be outside a safehouse the player may not use. Any failure is logged
     * and never propagated, so a teleport is not broken by an unavailable backtrack point.
     *
     * @param player player observed before or after its teleport
     * @param origin position observed before the move
     */
    void rememberOrigin(IsoPlayer player, Point origin) {
        try {
            if (player == null || player.isDead() || SUPPRESSED.contains(player) || !finite(origin)) {
                return;
            }
            String key = Accounts.key(player.getUsername());
            if (key == null || !allowedOrigin(player, origin)) {
                return;
            }
            writeBack(key, origin);
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to record a backtrack point for '{}'",
                    player == null ? null : player.getUsername(), exception);
        }
    }

    /**
     * Returns the names of all stored warps.
     *
     * @return normalized warp names in ascending order
     */
    List<String> warps() {
        return database.query(
                "SELECT name FROM places WHERE kind = ? ORDER BY name",
                row -> row.getString("name"), KIND_WARP);
    }

    private static boolean allowedOrigin(IsoPlayer player, Point origin) {
        SafeHouse safehouse = SafehouseUtils.getAt(origin.x(), origin.y());
        return safehouse == null || SafehouseUtils.isAllowed(safehouse, player);
    }

    private void writeBack(String key, Point point) {
        synchronized (backCache) {
            backCache.put(key, point);
            try {
                database.executeAsync(UPSERT, KIND_BACK, key,
                        (double) point.x(), (double) point.y(), (double) point.z())
                        .whenComplete((ignored, error) -> {
                            if (error != null) {
                                LOGGER.warn("Failed to save a backtrack point for '{}'", key, error);
                            }
                        });
            } catch (RuntimeException exception) {
                LOGGER.warn("Failed to queue a backtrack point for '{}'", key, exception);
            }
        }
    }

    private Point read(String kind, String name) {
        return database.queryOne(
                "SELECT x, y, z FROM places WHERE kind = ? AND name = ?",
                row -> new Point(row.getFloat("x"), row.getFloat("y"), row.getFloat("z")),
                kind, name).orElse(null);
    }

    private void write(String kind, String name, Point point) {
        if (point == null) {
            database.execute("DELETE FROM places WHERE kind = ? AND name = ?", kind, name);
            return;
        }
        database.execute(UPSERT, kind, name,
                (double) point.x(), (double) point.y(), (double) point.z());
    }

    private static boolean finite(Point point) {
        return point != null
                && Float.isFinite(point.x())
                && Float.isFinite(point.y())
                && Float.isFinite(point.z());
    }

    private static String warpKey(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }
}
