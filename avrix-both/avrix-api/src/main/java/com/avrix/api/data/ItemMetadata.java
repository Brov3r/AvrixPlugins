package com.avrix.api.data;

import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.inventory.InventoryItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Typed metadata stored in the Lua mod data of a single inventory item.
 * <p>
 * Values are written under flat namespaced string keys that include the owning plugin id, so
 * different plugins cannot collide. The item mod data table is replaced by the game when an item is
 * loaded, therefore this view never caches the table and reads it again through
 * {@link InventoryItem#getModData()} on every call.
 * <p>
 * The metadata is non-authoritative: a client and a dedicated server keep separate copies and this
 * class neither synchronizes nor persists them on its own. Item mod data is not thread-safe, so all
 * methods must be called from the game thread.
 */
public final class ItemMetadata {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemMetadata.class);

    private static final String KEY_PREFIX = "avrix:item:";
    private static final int MAX_TEXT_BYTES = 32_767;

    private final InventoryItem item;
    private final String pluginId;
    private final String keyPrefix;

    private ItemMetadata(InventoryItem item, String pluginId) {
        this.item = item;
        this.pluginId = pluginId;
        this.keyPrefix = KEY_PREFIX + pluginId.length() + ':' + pluginId + ':';
    }

    /**
     * Creates a metadata view for an item owned by the given plugin.
     * <p>
     * The view is not bound to the current mod data table, so it remains valid when the game
     * replaces that table while loading or copying the item.
     *
     * @param owner plugin that owns the metadata
     * @param item  inventory item whose mod data is accessed
     * @return metadata view for the item and plugin
     * @throws NullPointerException     if {@code owner}, {@code item} or the owner id is null
     * @throws IllegalArgumentException if the owner id is blank
     */
    public static ItemMetadata of(PluginData owner, InventoryItem item) {
        Objects.requireNonNull(owner, "owner cannot be null");
        Objects.requireNonNull(item, "item cannot be null");
        String pluginId = Objects.requireNonNull(owner.id(), "owner id cannot be null");
        if (pluginId.isBlank()) {
            throw new IllegalArgumentException("owner id cannot be blank");
        }
        return new ItemMetadata(item, pluginId);
    }

    /**
     * Stores a value in the item metadata.
     * <p>
     * The value is cast to the key type and encoded before it is written. A key or encoded value
     * that is malformed UTF-16 or longer than 32767 UTF-8 bytes is rejected without modifying the
     * item.
     *
     * @param key   typed key that declares the value type
     * @param value non-null value to store
     * @param <T>   value type declared by the key
     * @throws NullPointerException     if {@code key} or {@code value} is null
     * @throws IllegalArgumentException if the value is unsupported or does not match the key type,
     *                                  or the resulting key or value is malformed or too large
     */
    public <T> void set(DataKey<T> key, T value) {
        Objects.requireNonNull(key, "key cannot be null");
        Objects.requireNonNull(value, "value cannot be null");
        String encoded = DataValues.encode(DataValues.cast(key.type(), value));
        String flatKey = flatKey(key);
        validateText(flatKey, "Item metadata key");
        validateText(encoded, "Item metadata value");
        item.getModData().rawset(flatKey, encoded);
    }

    /**
     * Returns the value stored for the key.
     * <p>
     * The fallback is returned when the item has no mod data, the key is absent, or the stored value
     * is malformed or not compatible with the key type.
     *
     * @param key      typed key to read
     * @param fallback value returned when no compatible stored value exists
     * @param <T>      value type declared by the key
     * @return the stored value, or {@code fallback}
     * @throws NullPointerException if {@code key} is null
     */
    public <T> T get(DataKey<T> key, T fallback) {
        Objects.requireNonNull(key, "key cannot be null");
        return read(key, fallback);
    }

    /**
     * Reports whether a value compatible with the key is stored in the item metadata.
     *
     * @param key typed key to check
     * @return {@code true} if a stored value exists and matches the key type
     * @throws NullPointerException if {@code key} is null
     */
    public boolean has(DataKey<?> key) {
        Objects.requireNonNull(key, "key cannot be null");
        return read(key, null) != null;
    }

    /**
     * Removes the value stored for the key from the item metadata.
     *
     * @param key typed key to remove
     * @return {@code true} if a stored value was present and removed
     * @throws NullPointerException if {@code key} is null
     */
    public boolean remove(DataKey<?> key) {
        Objects.requireNonNull(key, "key cannot be null");
        if (!item.hasModData()) {
            return false;
        }
        KahluaTable table = item.getModData();
        String flatKey = flatKey(key);
        if (findOwn(table, flatKey) == null) {
            return false;
        }
        table.rawset(flatKey, null);
        return true;
    }

    /**
     * Removes every metadata value written by the owning plugin into the item.
     * <p>
     * Values written by other plugins and unrelated mod data keys are left untouched.
     */
    public void clear() {
        if (!item.hasModData()) {
            return;
        }
        KahluaTable table = item.getModData();
        List<Object> keys = new ArrayList<>();
        KahluaTableIterator iterator = table.iterator();
        while (iterator.advance()) {
            Object key = iterator.getKey();
            if (key instanceof String text && text.startsWith(keyPrefix)) {
                keys.add(key);
            }
        }
        for (Object key : keys) {
            table.rawset(key, null);
        }
    }

    private <T> T read(DataKey<T> key, T fallback) {
        if (!item.hasModData()) {
            return fallback;
        }
        Object stored = findOwn(item.getModData(), flatKey(key));
        if (stored == null) {
            return fallback;
        }
        if (!(stored instanceof String encoded)) {
            LOGGER.debug("Ignoring non-string item metadata value for key '{}' of plugin '{}'",
                    key.name(), pluginId);
            return fallback;
        }
        try {
            validateText(encoded, "Stored item metadata value");
            Object value = DataValues.decode(encoded);
            return key.type().isInstance(value) ? key.type().cast(value) : fallback;
        } catch (IllegalArgumentException malformed) {
            LOGGER.debug("Ignoring malformed item metadata value for key '{}' of plugin '{}'",
                    key.name(), pluginId, malformed);
            return fallback;
        }
    }

    private String flatKey(DataKey<?> key) {
        return keyPrefix + key.name();
    }

    private static Object findOwn(KahluaTable table, String flatKey) {
        if (table.getMetatable() == null) {
            return table.rawget(flatKey);
        }
        KahluaTableIterator iterator = table.iterator();
        while (iterator.advance()) {
            if (flatKey.equals(iterator.getKey())) {
                return iterator.getValue();
            }
        }
        return null;
    }

    private static void validateText(String text, String description) {
        int bytes = 0;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(index + 1))) {
                    throw new IllegalArgumentException(description + " contains an unpaired high surrogate");
                }
                bytes += 4;
                index++;
            } else if (Character.isLowSurrogate(character)) {
                throw new IllegalArgumentException(description + " contains an unpaired low surrogate");
            } else if (character < 0x80) {
                bytes++;
            } else if (character < 0x800) {
                bytes += 2;
            } else {
                bytes += 3;
            }
            if (bytes > MAX_TEXT_BYTES) {
                throw new IllegalArgumentException(description + " cannot exceed " + MAX_TEXT_BYTES
                        + " UTF-8 bytes");
            }
        }
    }
}
