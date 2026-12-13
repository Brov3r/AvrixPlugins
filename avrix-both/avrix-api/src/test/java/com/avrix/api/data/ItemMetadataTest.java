package com.avrix.api.data;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import se.krka.kahlua.j2se.J2SEPlatform;
import zombie.Lua.LuaManager;
import zombie.core.Translator;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoWorld;
import zombie.scripting.objects.Item;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link ItemMetadata}.
 */
class ItemMetadataTest {

    private static final UUID ACCOUNT = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    private static final DataKey<String> TEXT = DataKey.of("text", String.class);
    private static final DataKey<String> UNICODE = DataKey.of("unicode", String.class);
    private static final DataKey<String> BOUNDARY = DataKey.of("boundary", String.class);
    private static final DataKey<Boolean> FLAG = DataKey.of("flag", Boolean.class);
    private static final DataKey<Integer> COUNT = DataKey.of("count", Integer.class);
    private static final DataKey<Long> LAST_SEEN = DataKey.of("count", Long.class);
    private static final DataKey<UUID> ACCOUNT_KEY = DataKey.of("account", UUID.class);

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
    void roundTripsEverySupportedTypeThroughTheDocumentedFlatKey() {
        PluginData owner = plugin("mod");
        InventoryItem item = item("Base", "Hammer");
        ItemMetadata metadata = ItemMetadata.of(owner, item);

        metadata.set(TEXT, "value");
        metadata.set(DataKey.of("blank", String.class), "");
        metadata.set(FLAG, true);
        metadata.set(DataKey.of("int", Integer.class), Integer.MIN_VALUE);
        metadata.set(LAST_SEEN, Long.MAX_VALUE);
        metadata.set(DataKey.of("float", Float.class), 3.5f);
        metadata.set(DataKey.of("double", Double.class), -2.25d);
        metadata.set(ACCOUNT_KEY, ACCOUNT);

        assertThat(metadata.get(TEXT, "missing")).isEqualTo("value");
        assertThat(metadata.get(DataKey.of("blank", String.class), "missing")).isEmpty();
        assertThat(metadata.get(FLAG, false)).isTrue();
        assertThat(metadata.get(DataKey.of("int", Integer.class), 0)).isEqualTo(Integer.MIN_VALUE);
        assertThat(metadata.get(LAST_SEEN, -1L)).isEqualTo(Long.MAX_VALUE);
        assertThat(metadata.get(DataKey.of("float", Float.class), 0.0f)).isEqualTo(3.5f);
        assertThat(metadata.get(DataKey.of("double", Double.class), 0.0d)).isEqualTo(-2.25d);
        assertThat(metadata.get(ACCOUNT_KEY, null)).isEqualTo(ACCOUNT);
        assertThat(metadata.has(TEXT)).isTrue();
        assertThat(metadata.has(DataKey.of("blank", String.class))).isTrue();

        assertThat(item.getModData().rawget("avrix:item:3:mod:text")).isEqualTo("s:value");
        assertThat(item.getModData().rawget("avrix:item:3:mod:blank")).isEqualTo("s:");
        assertThat(item.getModData().rawget("avrix:item:3:mod:count"))
                .isEqualTo("l:9223372036854775807");
        assertThat(item.getModData().rawget("avrix:item:3:mod:account")).isEqualTo("u:" + ACCOUNT);
    }

    @Test
    void returnsTheFallbackAndReportsAbsenceForMissingOrIncompatibleValues() {
        InventoryItem item = item("Base", "Hammer");
        ItemMetadata metadata = ItemMetadata.of(plugin("mod"), item);

        assertThat(metadata.get(COUNT, -1)).isEqualTo(-1);
        assertThat(metadata.has(COUNT)).isFalse();

        metadata.set(COUNT, 7);

        assertThat(metadata.get(COUNT, -1)).isEqualTo(7);
        assertThat(metadata.has(COUNT)).isTrue();
        assertThat(metadata.get(LAST_SEEN, -1L)).isEqualTo(-1L);
        assertThat(metadata.has(LAST_SEEN)).isFalse();
        assertThat(metadata.get(TEXT, "fallback")).isEqualTo("fallback");
        assertThat(metadata.has(TEXT)).isFalse();
        assertThat(existingKeyCount(item)).isEqualTo(1);
    }

    @Test
    void removesTheValueByNameRegardlessOfTheDeclaredType() {
        InventoryItem item = item("Base", "Hammer");
        ItemMetadata metadata = ItemMetadata.of(plugin("mod"), item);
        metadata.set(COUNT, 7);

        assertThat(metadata.remove(LAST_SEEN)).isTrue();
        assertThat(metadata.has(COUNT)).isFalse();
        assertThat(item.getModData().rawget("avrix:item:3:mod:count")).isNull();
        assertThat(metadata.remove(LAST_SEEN)).isFalse();
    }

    @Test
    void keepsPluginsApartWhenIdsAndKeyNamesContainDelimiters() {
        InventoryItem item = item("Base", "Hammer");
        ItemMetadata shortId = ItemMetadata.of(plugin("mod"), item);
        ItemMetadata longId = ItemMetadata.of(plugin("mod:a"), item);
        DataKey<Integer> colonKey = DataKey.of("a:b", Integer.class);
        DataKey<Integer> plainKey = DataKey.of("b", Integer.class);

        shortId.set(colonKey, 1);
        longId.set(plainKey, 2);

        assertThat(item.getModData().rawget("avrix:item:3:mod:a:b")).isEqualTo("i:1");
        assertThat(item.getModData().rawget("avrix:item:5:mod:a:b")).isEqualTo("i:2");
        assertThat(shortId.get(colonKey, -1)).isEqualTo(1);
        assertThat(longId.get(plainKey, -1)).isEqualTo(2);
        assertThat(shortId.has(plainKey)).isFalse();
        assertThat(longId.has(colonKey)).isFalse();
    }

    @Test
    void clearsOnlyTheOwningPluginAndDoesNotAllocateModDataWhenNothingCanBeCleared() {
        InventoryItem item = item("Base", "Hammer");
        ItemMetadata first = ItemMetadata.of(plugin("mod"), item);
        ItemMetadata second = ItemMetadata.of(plugin("mod:a"), item);
        DataKey<Integer> firstKey = DataKey.of("a:b", Integer.class);
        DataKey<Integer> secondKey = DataKey.of("b", Integer.class);
        first.set(firstKey, 1);
        second.set(secondKey, 2);
        item.getModData().rawset("unrelated", "plain");

        first.clear();
        first.clear();

        assertThat(item.getModData().rawget("avrix:item:3:mod:a:b")).isNull();
        assertThat(first.has(firstKey)).isFalse();
        assertThat(second.get(secondKey, -1)).isEqualTo(2);
        assertThat(item.getModData().rawget("avrix:item:5:mod:a:b")).isEqualTo("i:2");
        assertThat(item.getModData().rawget("unrelated")).isEqualTo("plain");

        InventoryItem blank = item("Base", "Hammer");
        ItemMetadata blankMetadata = ItemMetadata.of(plugin("mod"), blank);

        assertThat(blankMetadata.get(COUNT, -1)).isEqualTo(-1);
        assertThat(blankMetadata.has(COUNT)).isFalse();
        assertThat(blankMetadata.remove(COUNT)).isFalse();
        blankMetadata.clear();

        assertThat(blank.hasModData()).isFalse();
        assertThatThrownBy(() -> ItemMetadata.of(plugin("   "), blank))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(blank.hasModData()).isFalse();
    }

    @Test
    void rejectsOversizedAndUnpairedSurrogateTextWithoutMutatingTheItem() {
        InventoryItem item = item("Base", "Hammer");
        ItemMetadata metadata = ItemMetadata.of(plugin("mod"), item);
        DataKey<String> keep = DataKey.of("keep", String.class);
        metadata.set(keep, "kept");

        String max = "é".repeat(16_382) + "a";
        assertThat(("s:" + max).getBytes(StandardCharsets.UTF_8)).hasSize(32_767);
        metadata.set(UNICODE, max);
        assertThat(metadata.get(UNICODE, "missing")).isEqualTo(max);

        String overflow = "é".repeat(16_383);
        assertThatThrownBy(() -> metadata.set(UNICODE, overflow)).isInstanceOf(IllegalArgumentException.class);
        assertThat(metadata.get(UNICODE, "missing")).isEqualTo(max);

        assertThatThrownBy(() -> metadata.set(keep, "\uD800")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metadata.set(keep, "x\uDC00")).isInstanceOf(IllegalArgumentException.class);
        assertThat(metadata.get(keep, "missing")).isEqualTo("kept");

        DataKey<String> brokenKey = DataKey.of("broken\uD800", String.class);
        assertThatThrownBy(() -> metadata.set(brokenKey, "value")).isInstanceOf(IllegalArgumentException.class);
        assertThat(metadata.has(brokenKey)).isFalse();

        metadata.set(DataKey.of("emoji", String.class), "😀");
        assertThat(metadata.get(DataKey.of("emoji", String.class), "missing")).isEqualTo("😀");
    }

    @Test
    void keepsTheViewUsableAfterTheGameReplacesTheModDataTableOnLoad() throws Exception {
        PluginData owner = plugin("mod");
        InventoryItem source = item("Base", "Hammer");
        ItemMetadata sourceMetadata = ItemMetadata.of(owner, source);
        String unicode = "ключ-\uD83D\uDE00-значение";
        String boundary = "é".repeat(16_382) + "a";
        sourceMetadata.set(TEXT, "hello");
        sourceMetadata.set(UNICODE, unicode);
        sourceMetadata.set(BOUNDARY, boundary);
        sourceMetadata.set(LAST_SEEN, Long.MAX_VALUE);
        sourceMetadata.set(FLAG, true);
        sourceMetadata.set(ACCOUNT_KEY, ACCOUNT);

        ByteBuffer buffer = ByteBuffer.allocate(1 << 20);
        source.saveWithSize(buffer, false);
        buffer.flip();

        InventoryItem target = item("Base", "Hammer");
        ItemMetadata targetMetadata = ItemMetadata.of(owner, target);
        assertThat(target.hasModData()).isFalse();

        InventoryItem loaded = InventoryItem.loadItem(buffer, IsoWorld.WorldVersion, true, target);

        assertThat(loaded).isSameAs(target);
        assertThat(buffer.hasRemaining()).isFalse();
        assertThat(target.hasModData()).isTrue();
        assertThat(targetMetadata.get(TEXT, "missing")).isEqualTo("hello");
        assertThat(targetMetadata.get(UNICODE, "missing")).isEqualTo(unicode);
        assertThat(targetMetadata.get(BOUNDARY, "missing")).isEqualTo(boundary);
        assertThat(targetMetadata.get(LAST_SEEN, -1L)).isEqualTo(Long.MAX_VALUE);
        assertThat(targetMetadata.get(FLAG, false)).isTrue();
        assertThat(targetMetadata.get(ACCOUNT_KEY, null)).isEqualTo(ACCOUNT);
        assertThat(targetMetadata.has(TEXT)).isTrue();
    }

    private static int existingKeyCount(InventoryItem item) {
        return item.hasModData() ? item.getModData().size() : 0;
    }

    private static PluginData plugin(String id) {
        PluginData owner = mock(PluginData.class);
        when(owner.id()).thenReturn(id);
        return owner;
    }

    private static InventoryItem item(String module, String name) {
        return new InventoryItem(module, name, name, new Item());
    }
}
