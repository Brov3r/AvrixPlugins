package com.avrix.api.data;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.core.Translator;
import zombie.inventory.InventoryItem;
import zombie.scripting.objects.Item;

import java.io.IOException;
import java.nio.ByteBuffer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Verifies that item metadata survives the full-table mod data synchronization used by the game.
 */
class ItemMetadataSyncTest {

    private static final int PACKET_WORLD_VERSION = 251;
    private static final String FLAT_COUNT_KEY = "avrix:item:3:mod:count";
    private static final String FOREIGN_KEY = "other:mod:marker";
    private static final String RECEIVER_ONLY_KEY = "receiver:only";
    private static final DataKey<Integer> COUNT = DataKey.of("count", Integer.class);
    private static final DataKey<String> LABEL = DataKey.of("label", String.class);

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
    void propagatesUpdatesAndRemovalsToTheMetadataViewOfTheReceivingItem() throws IOException {
        PluginData owner = plugin("mod");
        InventoryItem source = item();
        InventoryItem target = item();
        ItemMetadata sourceMetadata = ItemMetadata.of(owner, source);
        ItemMetadata targetMetadata = ItemMetadata.of(owner, target);

        sourceMetadata.set(COUNT, 1);
        sourceMetadata.set(LABEL, "initial");
        source.getModData().rawset(FOREIGN_KEY, "sent by another plugin");

        sendModData(source, target);

        assertThat(targetMetadata.get(COUNT, -1)).isEqualTo(1);
        assertThat(targetMetadata.get(LABEL, "missing")).isEqualTo("initial");
        assertThat(target.getModData().rawget(FOREIGN_KEY)).isEqualTo("sent by another plugin");

        assertThat(sourceMetadata.remove(COUNT)).isTrue();
        sourceMetadata.set(LABEL, "updated");
        target.getModData().rawset(RECEIVER_ONLY_KEY, "local value");

        sendModData(source, target);

        assertThat(targetMetadata.has(COUNT)).isFalse();
        assertThat(targetMetadata.get(COUNT, -1)).isEqualTo(-1);
        assertThat(target.getModData().rawget(FLAT_COUNT_KEY)).isNull();
        assertThat(targetMetadata.get(LABEL, "missing")).isEqualTo("updated");
        assertThat(target.getModData().rawget(FOREIGN_KEY)).isEqualTo("sent by another plugin");
        assertThat(target.getModData().rawget(RECEIVER_ONLY_KEY)).isNull();
    }

    /**
     * Sends the whole mod data table the way {@code SyncItemModDataPacket} does: the writer saves the
     * table into the packet buffer and the reader loads the buffer into the receiving item table.
     *
     * @param source item whose mod data acts as the sender snapshot
     * @param target item whose mod data receives the snapshot
     * @throws IOException if the table cannot be serialized
     */
    private static void sendModData(InventoryItem source, InventoryItem target) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(1 << 16);
        KahluaTable sourceTable = source.getModData();
        sourceTable.save(buffer);
        buffer.flip();

        KahluaTable targetTable = target.getModData();
        targetTable.load(buffer, PACKET_WORLD_VERSION);

        assertThat(buffer.hasRemaining()).isFalse();
    }

    private static PluginData plugin(String id) {
        PluginData owner = mock(PluginData.class);
        when(owner.id()).thenReturn(id);
        return owner;
    }

    private static InventoryItem item() {
        return new InventoryItem("Base", "Hammer", "Hammer", new Item());
    }
}
