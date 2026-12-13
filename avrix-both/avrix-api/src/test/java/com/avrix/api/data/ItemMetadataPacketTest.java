package com.avrix.api.data;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import se.krka.kahlua.j2se.J2SEPlatform;
import zombie.Lua.LuaManager;
import zombie.core.Translator;
import zombie.inventory.CompressIdenticalItems;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.iso.IsoWorld;
import zombie.scripting.objects.Item;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Verifies that item metadata survives the native inventory compression used when items are moved
 * between containers.
 */
class ItemMetadataPacketTest {

    private static final String MODULE = "Base";
    private static final String NOTEBOOK = "Notebook";
    private static final String OWNER_ID = "mod";
    private static final String FOREIGN_ID = "other";
    private static final DataKey<String> TEXT = DataKey.of("text", String.class);
    private static final DataKey<Long> LAST_SEEN = DataKey.of("lastSeen", Long.class);
    private static final DataKey<String> FOREIGN = DataKey.of("tag", String.class);
    private static final int FIRST_ID = 101;
    private static final int SECOND_ID = 102;
    private static final int THIRD_ID = 103;
    private static final int FOURTH_ID = 104;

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
    void keepsPerItemMetadataWhenIdenticalItemsAreCompressedAndRestored() throws Exception {
        PluginData owner = plugin(OWNER_ID);
        PluginData foreign = plugin(FOREIGN_ID);
        InventoryItem first = item(FIRST_ID);
        InventoryItem second = item(SECOND_ID);
        InventoryItem third = item(THIRD_ID);
        InventoryItem fourth = item(FOURTH_ID);

        tag(owner, foreign, first);
        tag(owner, foreign, second);
        ItemMetadata.of(owner, third).set(TEXT, "different");

        ArrayList<InventoryItem> source = new ArrayList<>(List.of(first, second, third, fourth));
        ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
        ArrayList<InventoryItem> saved = CompressIdenticalItems.save(buffer, source, null);

        assertThat(saved).containsExactlyElementsOf(source);
        buffer.flip();
        assertThat(buffer.getShort()).isEqualTo((short) 3);
        assertThat(buffer.getInt()).as("first two items share one compressed block").isEqualTo(2);
        buffer.position(0);

        ArrayList<InventoryItem> loaded;
        try (MockedStatic<InventoryItemFactory> factory = mockStatic(InventoryItemFactory.class)) {
            factory.when(() -> InventoryItemFactory.CreateItem(anyShort()))
                    .thenAnswer(invocation -> item(0));
            loaded = CompressIdenticalItems.load(buffer, IsoWorld.WorldVersion, null, null);
        }

        assertThat(buffer.hasRemaining()).isFalse();
        assertThat(loaded).hasSize(4).doesNotHaveDuplicates();
        assertThat(loaded).doesNotContainAnyElementsOf(source);
        assertThat(loaded).extracting(InventoryItem::getID)
                .containsExactly(FIRST_ID, SECOND_ID, THIRD_ID, FOURTH_ID);
        assertThat(loaded).allMatch(item -> (MODULE + "." + NOTEBOOK).equals(item.getFullType()));

        ItemMetadata firstMetadata = ItemMetadata.of(owner, loaded.get(0));
        ItemMetadata secondMetadata = ItemMetadata.of(owner, loaded.get(1));
        assertThat(firstMetadata.get(TEXT, "missing")).isEqualTo("bookmark");
        assertThat(secondMetadata.get(TEXT, "missing")).isEqualTo("bookmark");
        assertThat(firstMetadata.get(LAST_SEEN, -1L)).isEqualTo(Long.MAX_VALUE);
        assertThat(secondMetadata.get(LAST_SEEN, -1L)).isEqualTo(Long.MAX_VALUE);
        assertThat(ItemMetadata.of(foreign, loaded.get(0)).get(FOREIGN, "missing")).isEqualTo("shared");
        assertThat(ItemMetadata.of(foreign, loaded.get(1)).get(FOREIGN, "missing")).isEqualTo("shared");
        assertThat(firstMetadata.has(FOREIGN)).isFalse();
        assertThat(loaded.get(0).getModData().rawget("avrix:item:3:mod:text")).isEqualTo("s:bookmark");
        assertThat(loaded.get(1).getModData().rawget("avrix:item:3:mod:lastSeen"))
                .isEqualTo("l:9223372036854775807");
        assertThat(loaded.get(0).getModData().rawget("avrix:item:5:other:tag")).isEqualTo("s:shared");

        ItemMetadata thirdMetadata = ItemMetadata.of(owner, loaded.get(2));
        assertThat(thirdMetadata.get(TEXT, "missing")).isEqualTo("different");
        assertThat(thirdMetadata.get(LAST_SEEN, -1L)).isEqualTo(-1L);
        assertThat(thirdMetadata.has(FOREIGN)).isFalse();

        assertThat(loaded.get(3).hasModData()).isFalse();
        ItemMetadata fourthMetadata = ItemMetadata.of(owner, loaded.get(3));
        assertThat(fourthMetadata.get(TEXT, "missing")).isEqualTo("missing");
        assertThat(fourthMetadata.has(LAST_SEEN)).isFalse();
        assertThat(loaded.get(3).hasModData()).isFalse();

        assertThat(loaded.get(0).getModData()).isNotSameAs(loaded.get(1).getModData());
        secondMetadata.set(TEXT, "changed");
        assertThat(firstMetadata.get(TEXT, "missing")).isEqualTo("bookmark");
        assertThat(secondMetadata.get(LAST_SEEN, -1L)).isEqualTo(Long.MAX_VALUE);
        assertThat(ItemMetadata.of(foreign, loaded.get(1)).get(FOREIGN, "missing")).isEqualTo("shared");
        assertThat(loaded.get(0).getModData().rawget("avrix:item:3:mod:text")).isEqualTo("s:bookmark");

        ItemMetadata.of(foreign, loaded.get(0)).set(FOREIGN, "changed-too");
        assertThat(ItemMetadata.of(foreign, loaded.get(1)).get(FOREIGN, "missing")).isEqualTo("shared");
        assertThat(firstMetadata.get(TEXT, "missing")).isEqualTo("bookmark");
        assertThat(thirdMetadata.get(TEXT, "missing")).isEqualTo("different");
    }

    private static void tag(PluginData owner, PluginData foreign, InventoryItem item) {
        ItemMetadata.of(owner, item).set(TEXT, "bookmark");
        ItemMetadata.of(owner, item).set(LAST_SEEN, Long.MAX_VALUE);
        ItemMetadata.of(foreign, item).set(FOREIGN, "shared");
    }

    private static PluginData plugin(String id) {
        PluginData owner = mock(PluginData.class);
        when(owner.id()).thenReturn(id);
        return owner;
    }

    private static InventoryItem item(int id) {
        InventoryItem item = new InventoryItem(MODULE, NOTEBOOK, NOTEBOOK, new Item());
        item.setID(id);
        return item;
    }
}
