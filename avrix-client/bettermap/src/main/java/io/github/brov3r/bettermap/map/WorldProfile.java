package io.github.brov3r.bettermap.map;

import com.avrix.api.data.Data;
import com.avrix.api.data.PersistentData;
import com.avrix.plugins.PluginData;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.GameMode;
import zombie.network.GameClient;
import zombie.network.ServerOptions;
import zombie.vehicles.BaseVehicle;

/**
 * Per-world map profile session that loads, merges and persists map preferences and automatic markers.
 */
final class WorldProfile {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldProfile.class);
    private static final String SCOPE = "map-profile-v1";
    private static final String PROFILE_KEY = "profile";
    private static final String MINI_KEY = "mini";
    private static final String VEHICLES_KEY = "vehicles-v1";
    private static final long SAMPLE_INTERVAL_NANOS = 200_000_000L;
    private static final long SAVE_INTERVAL_NANOS = 4_000_000_000L;

    private final Object lock = new Object();
    private final Map<MapSession.Category, MapScene.Point> pendingAutomatic = new LinkedHashMap<>();

    private volatile boolean readyState;
    private volatile boolean closed;
    private volatile MapProfile profile = MapProfile.defaults();
    private volatile boolean miniRequested = true;
    private volatile VehicleMemory vehicles = new VehicleMemory();

    private PersistentData data;
    private boolean writable;
    private boolean resolved;
    private boolean profileDirty;
    private boolean miniDirty;
    private boolean pendingMini;
    private boolean pendingFlush;
    private long lastSaveNanos;
    private long lastSampleNanos;

    private boolean wasDriving;
    private boolean hasVehiclePoint;
    private float lastVehicleX;
    private float lastVehicleY;

    /**
     * Creates a profile session for the current world and starts loading its saved record asynchronously.
     * Must be called on the game thread while the game state used for the storage key is stable.
     *
     * @param owner plugin metadata that owns the profile record
     */
    WorldProfile(PluginData owner) {
        try {
            String key = sessionKey();
            Data.loadCustomAsync(owner, SCOPE, key).whenComplete(this::onLoaded);
        } catch (RuntimeException exception) {
            LOGGER.warn("BetterMap profile storage is unavailable; continuing with an in-memory profile.",
                    exception);
            synchronized (lock) {
                fallBackToMemoryLocked();
            }
        }
    }

    /**
     * Reports whether the profile has finished loading or has fallen back to memory-only state.
     *
     * @return true when the profile is resolved and this session is still open
     */
    boolean ready() {
        return readyState && !closed;
    }

    /**
     * Returns the latest immutable profile snapshot and is safe to call from any thread after {@link #ready()}.
     *
     * @return current profile snapshot
     */
    MapProfile current() {
        return profile;
    }

    /**
     * Returns the requested minimap visibility and is safe to call from any thread after {@link #ready()}.
     *
     * @return true when the minimap is requested to be visible
     */
    boolean mini() {
        return miniRequested;
    }

    VehicleMemory vehicles() {
        return vehicles;
    }

    /**
     * Merges a widget change made from an expected snapshot with the live profile and queues persistence.
     * Fresh pins added since the expected snapshot are preserved, while deletions matching the expected
     * snapshot are accepted.
     *
     * @param expected profile snapshot the widget based its change on
     * @param latest profile proposed by the widget
     * @return actual profile snapshot after merging
     */
    MapProfile update(MapProfile expected, MapProfile latest) {
        synchronized (lock) {
            if (closed || !resolved || latest == null) {
                return profile;
            }
            MapProfile current = profile;
            MapProfile base = expected == null ? current : expected;
            MapProfile merged = base == current || base.pins().equals(current.pins())
                    ? latest : current.mergeAutomatic(base, latest);
            if (!merged.equals(current)) {
                profile = merged;
                if (writable) {
                    profileDirty = true;
                }
            }
            return profile;
        }
    }

    /**
     * Changes the minimap visibility preference, persisting and flushing the change when storage is ready.
     * Must be called on the game thread when the preference changes.
     *
     * @param requested new minimap visibility preference
     */
    void mini(boolean requested) {
        synchronized (lock) {
            if (closed || miniRequested == requested) {
                return;
            }
            miniRequested = requested;
            if (!resolved) {
                pendingMini = true;
                return;
            }
            if (writable) {
                writeLocked(profileDirty, true);
            }
        }
    }

    /**
     * Samples the driver vehicle at most once per 200 ms and records a parking marker when the driver
     * has become a pedestrian. Passengers and dead players do not create parking markers.
     * Must be called on the game thread.
     *
     * @param player local player to sample
     */
    void sample(IsoPlayer player) {
        long now = System.nanoTime();
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (lastSampleNanos != 0L && now - lastSampleNanos < SAMPLE_INTERVAL_NANOS) {
                return;
            }
            lastSampleNanos = now;
            trackParkingLocked(player);
            if (resolved && writable && (profileDirty || miniDirty || vehicles.dirty())
                    && now - lastSaveNanos >= SAVE_INTERVAL_NANOS) {
                writeLocked(profileDirty, miniDirty);
            }
        }
    }

    /**
     * Records a death marker for the player, resets vehicle tracking and flushes the profile.
     * Must be called on the game thread.
     *
     * @param player player whose death was reported
     */
    void death(IsoPlayer player) {
        MapScene.Point point = playerPoint(player);
        synchronized (lock) {
            if (closed) {
                return;
            }
            clearVehicleTrackingLocked();
            if (point != null) {
                applyAutomaticLocked(MapSession.Category.DEATH, point);
            }
            if (!resolved) {
                pendingFlush = true;
                return;
            }
            writeLocked(true, true);
        }
    }

    /**
     * Forces the current profile and minimap preference to be written and flushed asynchronously.
     */
    void flush() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (!resolved) {
                pendingFlush = true;
                return;
            }
            writeLocked(true, true);
        }
    }

    /**
     * Closes only this profile session after flushing pending changes. Late updates and callbacks are ignored.
     * Global data storage lifecycle remains the responsibility of the plugin shutdown path.
     */
    void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (resolved) {
                writeLocked(true, true);
            }
            closed = true;
            readyState = false;
            data = null;
            writable = false;
            profileDirty = false;
            miniDirty = false;
            pendingMini = false;
            pendingFlush = false;
            pendingAutomatic.clear();
            clearVehicleTrackingLocked();
        }
    }

    private static String sessionKey() {
        if (GameClient.client) {
            return MapProfile.key("MP", GameClient.ip, Integer.toString(GameClient.port),
                    Integer.toString(ServerOptions.instance.resetId.getValue()), GameClient.username);
        }
        GameMode gameMode = Core.getInstance().getGameMode();
        String modeName = gameMode == null ? "" : gameMode.toString();
        return MapProfile.key("SP", modeName, Core.gameSaveWorld(), "0");
    }

    private void onLoaded(PersistentData loaded, Throwable error) {
        synchronized (lock) {
            if (closed || resolved) {
                return;
            }
            if (error != null || loaded == null) {
                LOGGER.warn("BetterMap profile storage failed to load; continuing with an in-memory profile.",
                        error);
                fallBackToMemoryLocked();
                return;
            }
            MapProfile restored;
            boolean storedMini = true;
            try {
                if (loaded.has(PROFILE_KEY)) {
                    String encoded = loaded.getString(PROFILE_KEY, null);
                    if (encoded == null) {
                        throw new IllegalArgumentException("Stored profile value is not text");
                    }
                    restored = MapProfile.decode(encoded);
                } else {
                    restored = MapProfile.defaults();
                }
                if (!pendingMini && loaded.has(MINI_KEY)) {
                    storedMini = loaded.getBoolean(MINI_KEY, true);
                }
            } catch (RuntimeException exception) {
                LOGGER.warn("BetterMap profile data is corrupted or unreadable; continuing with an in-memory "
                        + "profile ({}).", exception.getClass().getSimpleName());
                fallBackToMemoryLocked();
                return;
            }
            try {
                if (loaded.has(VEHICLES_KEY)) {
                    vehicles = VehicleMemory.decode(loaded.getString(VEHICLES_KEY, ""));
                }
            } catch (RuntimeException exception) {
                LOGGER.warn("Cannot load saved vehicle locations. Other map data is unaffected.", exception);
            }
            data = loaded;
            writable = true;
            profile = applyPendingAutomaticLocked(restored);
            boolean flushPending = pendingFlush;
            boolean miniPending = pendingMini;
            if (!pendingMini) {
                miniRequested = storedMini;
            }
            if (miniPending) {
                miniDirty = true;
            }
            pendingFlush = false;
            pendingMini = false;
            resolved = true;
            readyState = true;
            lastSaveNanos = System.nanoTime();
            if (flushPending) {
                writeLocked(true, true);
            } else if (miniPending) {
                writeLocked(profileDirty, true);
            }
        }
    }

    private void fallBackToMemoryLocked() {
        data = null;
        writable = false;
        profile = applyPendingAutomaticLocked(MapProfile.defaults());
        profileDirty = false;
        miniDirty = false;
        pendingMini = false;
        pendingFlush = false;
        resolved = true;
        readyState = true;
        lastSaveNanos = System.nanoTime();
    }

    private MapProfile applyPendingAutomaticLocked(MapProfile base) {
        if (pendingAutomatic.isEmpty()) {
            return base;
        }
        MapProfile result = base;
        for (Map.Entry<MapSession.Category, MapScene.Point> entry : pendingAutomatic.entrySet()) {
            result = result.automatic(entry.getKey(), entry.getValue());
        }
        pendingAutomatic.clear();
        profileDirty = true;
        return result;
    }

    private void applyAutomaticLocked(MapSession.Category category, MapScene.Point point) {
        if (closed || point == null) {
            return;
        }
        profile = profile.automatic(category, point);
        if (!resolved) {
            pendingAutomatic.remove(category);
            pendingAutomatic.put(category, point);
            return;
        }
        profileDirty = true;
    }

    private void trackParkingLocked(IsoPlayer player) {
        if (player == null || player.isDead()) {
            clearVehicleTrackingLocked();
            return;
        }
        BaseVehicle vehicle = player.getVehicle();
        if (vehicle != null) {
            if (!vehicle.isDriver(player)) {
                clearVehicleTrackingLocked();
                return;
            }
            float x = vehicle.getX();
            float y = vehicle.getY();
            if (Float.isFinite(x) && Float.isFinite(y)) {
                lastVehicleX = x;
                lastVehicleY = y;
                hasVehiclePoint = true;
                wasDriving = true;
            }
            return;
        }
        if (wasDriving && hasVehiclePoint) {
            MapScene.Point point = new MapScene.Point(lastVehicleX, lastVehicleY);
            clearVehicleTrackingLocked();
            applyAutomaticLocked(MapSession.Category.PARKING, point);
        } else {
            clearVehicleTrackingLocked();
        }
    }

    private void clearVehicleTrackingLocked() {
        wasDriving = false;
        hasVehiclePoint = false;
        lastVehicleX = 0f;
        lastVehicleY = 0f;
    }

    private static MapScene.Point playerPoint(IsoPlayer player) {
        if (player == null) {
            return null;
        }
        float x = player.getX();
        float y = player.getY();
        return Float.isFinite(x) && Float.isFinite(y) ? new MapScene.Point(x, y) : null;
    }

    private void writeLocked(boolean includeProfile, boolean includeMini) {
        if (data == null || !writable || (!includeProfile && !includeMini && !vehicles.dirty())) {
            return;
        }
        try {
            if (includeProfile) {
                data.set(PROFILE_KEY, profile.encode());
                profileDirty = false;
            }
            if (includeMini) {
                data.set(MINI_KEY, miniRequested);
                miniDirty = false;
            }
            if (vehicles.dirty()) {
                data.set(VEHICLES_KEY, vehicles.encode());
            }
            data.flushAsync().whenComplete((ignored, error) -> onFlushComplete(error));
            lastSaveNanos = System.nanoTime();
        } catch (RuntimeException exception) {
            writable = false;
            data = null;
            profileDirty = false;
            miniDirty = false;
            LOGGER.warn("BetterMap profile save failed; continuing with an in-memory profile.", exception);
        }
    }

    private void onFlushComplete(Throwable error) {
        if (error == null) {
            return;
        }
        synchronized (lock) {
            if (closed) {
                return;
            }
            writable = false;
            data = null;
            profileDirty = false;
            miniDirty = false;
            LOGGER.warn("BetterMap profile flush failed; continuing with an in-memory profile.", error);
        }
    }
}
