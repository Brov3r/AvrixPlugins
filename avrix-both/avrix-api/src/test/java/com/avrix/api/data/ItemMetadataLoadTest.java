package com.avrix.api.data;

import com.avrix.core.Metadata;
import com.avrix.plugins.PluginData;
import com.avrix.utils.Constants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.j2se.J2SEPlatform;
import zombie.Lua.LuaManager;
import zombie.core.Translator;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoWorld;
import zombie.scripting.objects.Item;

import java.nio.ByteBuffer;

import static org.mockito.Mockito.mockStatic;

/**
 * Load-scale round-trip check for {@link ItemMetadata} through native item serialization.
 */
class ItemMetadataLoadTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemMetadataLoadTest.class);

    private static final int ITEMS = 1024;
    private static final int PLUGINS = 16;
    private static final int VALUES_PER_PLUGIN = 6;
    private static final int WARMUP_ITEMS = 32;
    private static final int BUFFER_BYTES = 4 << 20;
    private static final int MUTATED_PLUGIN = PLUGINS / 2;

    private static final DataKey<Long> LONG = DataKey.of("long", Long.class);
    private static final DataKey<String> TEXT = DataKey.of("text", String.class);
    private static final DataKey<Boolean> FLAG = DataKey.of("flag", Boolean.class);
    private static final DataKey<Integer> INTEGER = DataKey.of("integer", Integer.class);
    private static final DataKey<Float> FLOAT = DataKey.of("float", Float.class);
    private static final DataKey<Double> DOUBLE = DataKey.of("double", Double.class);

    private static final String MISSING_TEXT = "";
    private static final long NANOS_PER_MICRO = 1_000L;

    private J2SEPlatform previousPlatform;
    private MockedStatic<Translator> translations;

    @BeforeEach
    void setUp() {
        previousPlatform = LuaManager.platform;
        LuaManager.platform = new J2SEPlatform();
        translations = mockStatic(Translator.class);
    }

    @AfterEach
    void tearDown() {
        translations.close();
        LuaManager.platform = previousPlatform;
    }

    @Test
    void roundTripsPreparedViewsThroughNativeItemLoad() throws Exception {
        PluginData[] plugins = plugins();
        warmUp(plugins);

        InventoryItem[] sourceItems = new InventoryItem[ITEMS];
        ItemMetadata[][] sourceViews = new ItemMetadata[ITEMS][PLUGINS];
        prepareViews(plugins, sourceItems, sourceViews);

        long writeStart = System.nanoTime();
        for (int itemIndex = 0; itemIndex < ITEMS; itemIndex++) {
            for (int pluginIndex = 0; pluginIndex < PLUGINS; pluginIndex++) {
                write(sourceViews[itemIndex][pluginIndex], itemIndex, pluginIndex);
            }
        }
        long writeMicros = elapsedMicros(writeStart);

        long readChecksum = 0L;
        long readStart = System.nanoTime();
        for (int itemIndex = 0; itemIndex < ITEMS; itemIndex++) {
            for (int pluginIndex = 0; pluginIndex < PLUGINS; pluginIndex++) {
                readChecksum = readChecksum * 31L + checksum(sourceViews[itemIndex][pluginIndex]);
            }
        }
        long readMicros = elapsedMicros(readStart);

        long initialExpectedChecksum = expectedChecksum(false);
        if (readChecksum != initialExpectedChecksum) {
            throw new AssertionError("Initial item metadata checksum mismatch: expected "
                    + initialExpectedChecksum + " but was " + readChecksum);
        }

        InventoryItem[] firstLoadedItems = new InventoryItem[ITEMS];
        ItemMetadata[][] firstLoadedViews = new ItemMetadata[ITEMS][PLUGINS];
        prepareViews(plugins, firstLoadedItems, firstLoadedViews);

        ByteBuffer buffer = ByteBuffer.allocate(BUFFER_BYTES);
        long saveLoadStart = System.nanoTime();
        long saveLoadBytes = saveAndLoad(sourceItems, firstLoadedItems, buffer);
        long saveLoadMicros = elapsedMicros(saveLoadStart);

        verifyValues(firstLoadedViews, false);

        long mutateStart = System.nanoTime();
        for (int itemIndex = 0; itemIndex < ITEMS; itemIndex++) {
            firstLoadedViews[itemIndex][MUTATED_PLUGIN].set(LONG, changedLongValue(itemIndex));
        }
        long mutateMicros = elapsedMicros(mutateStart);

        InventoryItem[] secondLoadedItems = new InventoryItem[ITEMS];
        ItemMetadata[][] secondLoadedViews = new ItemMetadata[ITEMS][PLUGINS];
        prepareViews(plugins, secondLoadedItems, secondLoadedViews);

        long reloadStart = System.nanoTime();
        long reloadBytes = saveAndLoad(firstLoadedItems, secondLoadedItems, buffer);
        long reloadMicros = elapsedMicros(reloadStart);

        verifyValues(secondLoadedViews, true);

        LOGGER.info("ITEM_LOAD items={} plugins={} valuesPerPlugin={} writeUs={} readUs={} "
                        + "checksum={} saveLoadUs={} saveLoadBytes={} mutateUs={} reloadUs={} reloadBytes={}",
                ITEMS, PLUGINS, VALUES_PER_PLUGIN, writeMicros, readMicros, readChecksum,
                saveLoadMicros, saveLoadBytes, mutateMicros, reloadMicros, reloadBytes);
    }

    private static PluginData[] plugins() {
        PluginData[] plugins = new PluginData[PLUGINS];
        for (int index = 0; index < PLUGINS; index++) {
            Metadata metadata = new Metadata.Builder()
                    .schema(Constants.METADATA_SCHEMA)
                    .id("owner-" + index)
                    .name("Owner " + index)
                    .version("1.0.0")
                    .build();
            plugins[index] = new PluginData(metadata);
        }
        return plugins;
    }

    private static void prepareViews(PluginData[] plugins, InventoryItem[] items, ItemMetadata[][] views) {
        for (int itemIndex = 0; itemIndex < ITEMS; itemIndex++) {
            items[itemIndex] = item();
            for (int pluginIndex = 0; pluginIndex < PLUGINS; pluginIndex++) {
                views[itemIndex][pluginIndex] = ItemMetadata.of(plugins[pluginIndex], items[itemIndex]);
            }
        }
    }

    private static void warmUp(PluginData[] plugins) throws Exception {
        ByteBuffer buffer = ByteBuffer.allocate(BUFFER_BYTES);
        for (int itemIndex = 0; itemIndex < WARMUP_ITEMS; itemIndex++) {
            InventoryItem source = item();
            InventoryItem target = item();
            for (int pluginIndex = 0; pluginIndex < plugins.length; pluginIndex++) {
                ItemMetadata metadata = ItemMetadata.of(plugins[pluginIndex], source);
                write(metadata, itemIndex, pluginIndex);
                metadata.get(LONG, Long.MIN_VALUE);
                metadata.get(TEXT, MISSING_TEXT);
                metadata.get(FLAG, false);
                metadata.get(INTEGER, Integer.MIN_VALUE);
                metadata.get(FLOAT, Float.NaN);
                metadata.get(DOUBLE, Double.NaN);
            }
            buffer.clear();
            source.saveWithSize(buffer, false);
            buffer.flip();
            InventoryItem.loadItem(buffer, IsoWorld.WorldVersion, true, target);
        }
    }

    private static void write(ItemMetadata metadata, int itemIndex, int pluginIndex) {
        metadata.set(LONG, longValue(itemIndex, pluginIndex));
        metadata.set(TEXT, textValue(itemIndex, pluginIndex));
        metadata.set(FLAG, flagValue(itemIndex, pluginIndex));
        metadata.set(INTEGER, integerValue(itemIndex, pluginIndex));
        metadata.set(FLOAT, floatValue(itemIndex, pluginIndex));
        metadata.set(DOUBLE, doubleValue(itemIndex, pluginIndex));
    }

    private static long checksum(ItemMetadata metadata) {
        long value = metadata.get(LONG, Long.MIN_VALUE);
        value = value * 31L + metadata.get(TEXT, MISSING_TEXT).hashCode();
        value = value * 31L + (metadata.get(FLAG, false) ? 1L : 0L);
        value = value * 31L + metadata.get(INTEGER, Integer.MIN_VALUE);
        value = value * 31L + Float.floatToIntBits(metadata.get(FLOAT, Float.NaN));
        return value * 31L + Double.doubleToLongBits(metadata.get(DOUBLE, Double.NaN));
    }

    private static long expectedChecksum(boolean mutated) {
        long checksum = 0L;
        for (int itemIndex = 0; itemIndex < ITEMS; itemIndex++) {
            for (int pluginIndex = 0; pluginIndex < PLUGINS; pluginIndex++) {
                checksum = checksum * 31L + expectedChecksum(itemIndex, pluginIndex, mutated);
            }
        }
        return checksum;
    }

    private static long expectedChecksum(int itemIndex, int pluginIndex, boolean mutated) {
        long value = mutated && pluginIndex == MUTATED_PLUGIN
                ? changedLongValue(itemIndex)
                : longValue(itemIndex, pluginIndex);
        value = value * 31L + textValue(itemIndex, pluginIndex).hashCode();
        value = value * 31L + (flagValue(itemIndex, pluginIndex) ? 1L : 0L);
        value = value * 31L + integerValue(itemIndex, pluginIndex);
        value = value * 31L + Float.floatToIntBits(floatValue(itemIndex, pluginIndex));
        return value * 31L + Double.doubleToLongBits(doubleValue(itemIndex, pluginIndex));
    }

    private static long saveAndLoad(InventoryItem[] source, InventoryItem[] targets, ByteBuffer buffer)
            throws Exception {
        long totalBytes = 0L;
        for (int index = 0; index < source.length; index++) {
            buffer.clear();
            source[index].saveWithSize(buffer, false);
            totalBytes += buffer.position();
            buffer.flip();
            InventoryItem loaded = InventoryItem.loadItem(buffer, IsoWorld.WorldVersion, true, targets[index]);
            if (loaded != targets[index]) {
                throw new AssertionError("Native load returned a different item at index " + index);
            }
            if (buffer.hasRemaining()) {
                throw new AssertionError("Native load left unread bytes at index " + index);
            }
        }
        return totalBytes;
    }

    private static void verifyValues(ItemMetadata[][] views, boolean mutated) {
        for (int itemIndex = 0; itemIndex < ITEMS; itemIndex++) {
            for (int pluginIndex = 0; pluginIndex < PLUGINS; pluginIndex++) {
                ItemMetadata metadata = views[itemIndex][pluginIndex];
                long expectedLong = mutated && pluginIndex == MUTATED_PLUGIN
                        ? changedLongValue(itemIndex)
                        : longValue(itemIndex, pluginIndex);
                verify(metadata, LONG, expectedLong, itemIndex, pluginIndex);
                verify(metadata, TEXT, textValue(itemIndex, pluginIndex), itemIndex, pluginIndex);
                verify(metadata, FLAG, flagValue(itemIndex, pluginIndex), itemIndex, pluginIndex);
                verify(metadata, INTEGER, integerValue(itemIndex, pluginIndex), itemIndex, pluginIndex);
                verify(metadata, FLOAT, floatValue(itemIndex, pluginIndex), itemIndex, pluginIndex);
                verify(metadata, DOUBLE, doubleValue(itemIndex, pluginIndex), itemIndex, pluginIndex);
            }
        }
    }

    private static <T> void verify(ItemMetadata metadata, DataKey<T> key, T expected,
                                   int itemIndex, int pluginIndex) {
        T actual = metadata.get(key, null);
        if (!expected.equals(actual)) {
            throw new AssertionError("Item metadata mismatch for key '" + key.name() + "' at item "
                    + itemIndex + ", plugin " + pluginIndex + ": expected " + expected + " but was " + actual);
        }
    }

    private static long longValue(int itemIndex, int pluginIndex) {
        return (long) itemIndex * 1_000_003L + pluginIndex * 7_919L;
    }

    private static long changedLongValue(int itemIndex) {
        return longValue(itemIndex, MUTATED_PLUGIN) + 1_000_000_007L;
    }

    private static String textValue(int itemIndex, int pluginIndex) {
        return "owner-" + pluginIndex + "/notebook-" + itemIndex;
    }

    private static boolean flagValue(int itemIndex, int pluginIndex) {
        return ((itemIndex * 31 + pluginIndex) & 1) == 0;
    }

    private static int integerValue(int itemIndex, int pluginIndex) {
        return itemIndex * 31 + pluginIndex;
    }

    private static float floatValue(int itemIndex, int pluginIndex) {
        return itemIndex * 0.5f + pluginIndex;
    }

    private static double doubleValue(int itemIndex, int pluginIndex) {
        return itemIndex * 0.25d - pluginIndex;
    }

    private static InventoryItem item() {
        return new InventoryItem("Base", "Notebook", "Notebook", new Item());
    }

    private static long elapsedMicros(long startNanos) {
        return (System.nanoTime() - startNanos) / NANOS_PER_MICRO;
    }
}
