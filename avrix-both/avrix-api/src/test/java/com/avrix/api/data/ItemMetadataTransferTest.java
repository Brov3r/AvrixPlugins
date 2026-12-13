package com.avrix.api.data;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import se.krka.kahlua.j2se.J2SEPlatform;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.network.GameServer;
import zombie.scripting.objects.Item;

import java.nio.ByteBuffer;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Verifies that item metadata survives native item transfers and world item persistence.
 */
class ItemMetadataTransferTest {

    private static final DataKey<String> LABEL = DataKey.of("label", String.class);
    private static final DataKey<Long> LAST_SEEN = DataKey.of("seen", Long.class);
    private static final DataKey<UUID> ACCOUNT_KEY = DataKey.of("account", UUID.class);
    private static final String ALPHA_LABEL = "alpha metadata";
    private static final String BETA_LABEL = "beta metadata";
    private static final UUID ACCOUNT = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    private static final String FOREIGN_KEY = "foreign";
    private static final String FOREIGN_VALUE = "left by another mod";
    private static final int ITEM_ID = 41;
    private static final short REGISTRY_ID = -1;

    private J2SEPlatform previousPlatform;
    private IsoCell previousCell;
    private MockedStatic<Translator> translations;

    @BeforeEach
    void setUp() {
        previousPlatform = LuaManager.platform;
        LuaManager.platform = new J2SEPlatform();
        previousCell = IsoWorld.instance.currentCell;
        IsoWorld.instance.currentCell = null;
        translations = mockStatic(Translator.class);
    }

    @AfterEach
    void tearDown() {
        translations.close();
        IsoWorld.instance.currentCell = previousCell;
        LuaManager.platform = previousPlatform;
    }

    @Test
    void keepsMetadataWhenNativeContainerTransferMovesTheItemBackAndForth() {
        PluginData alpha = plugin("alpha");
        PluginData beta = plugin("beta");
        ItemContainer playerInventory = new ItemContainer("inventory", null, mock(IsoPlayer.class));
        IsoObject crateObject = new IsoObject();
        ItemContainer crate = new ItemContainer("crate", null, crateObject);
        crateObject.setContainer(crate);
        InventoryItem notebook = item("Base", "Notebook", ITEM_ID);
        playerInventory.AddItem(notebook);
        mark(notebook, alpha, beta);

        assertThat(crate.AddItem(notebook)).isSameAs(notebook);

        assertThat(playerInventory.getItems()).doesNotContain(notebook);
        assertThat(crate.getItems()).containsExactly(notebook);
        assertThat(notebook.getContainer()).isSameAs(crate);
        assertThat(notebook.getID()).isEqualTo(ITEM_ID);
        assertMetadata(notebook, alpha, beta);

        assertThat(playerInventory.AddItem(notebook)).isSameAs(notebook);

        assertThat(crate.getItems()).isEmpty();
        assertThat(playerInventory.getItems()).containsExactly(notebook);
        assertThat(notebook.getContainer()).isSameAs(playerInventory);
        assertThat(notebook.getID()).isEqualTo(ITEM_ID);
        assertMetadata(notebook, alpha, beta);
    }

    @Test
    void keepsMetadataWhenAWorldItemIsSavedAndLoadedBack() throws Exception {
        PluginData alpha = plugin("alpha");
        PluginData beta = plugin("beta");
        InventoryItem notebook = item("Base", "Notebook", ITEM_ID);
        mark(notebook, alpha, beta);
        IsoWorldInventoryObject dropped = new IsoWorldInventoryObject(null);
        dropped.item = notebook;
        dropped.xoff = 0.25f;
        dropped.yoff = 0.5f;
        dropped.zoff = 0.75f;
        notebook.setWorldItem(dropped);

        ByteBuffer buffer = ByteBuffer.allocate(1 << 20);
        dropped.save(buffer, false);
        buffer.flip();

        InventoryItem restored;
        IsoObject restoredObject;
        boolean previousServer = GameServer.server;
        GameServer.server = true;
        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(REGISTRY_ID))
                    .thenAnswer(invocation -> item("Base", "Notebook", 0));
            restoredObject = IsoObject.factoryFromFileInput(null, buffer);
            assertThat(restoredObject).isInstanceOf(IsoWorldInventoryObject.class);
            restoredObject.load(buffer, IsoWorld.WorldVersion, false);
            restored = ((IsoWorldInventoryObject) restoredObject).getItem();
        } finally {
            GameServer.server = previousServer;
        }

        assertThat(restored).isNotSameAs(notebook);
        assertThat(restored.getID()).isEqualTo(ITEM_ID);
        assertThat(restored.getWorldItem()).isSameAs(restoredObject);
        assertThat(buffer.hasRemaining()).isFalse();
        assertMetadata(restored, alpha, beta);

        ItemContainer inventory = new ItemContainer("inventory", null, mock(IsoPlayer.class));
        assertThat(inventory.AddItem(restored)).isSameAs(restored);
        assertThat(inventory.getItems()).containsExactly(restored);
        assertThat(restored.getContainer()).isSameAs(inventory);
        assertMetadata(restored, alpha, beta);
    }

    private static void mark(InventoryItem item, PluginData alpha, PluginData beta) {
        ItemMetadata.of(alpha, item).set(LABEL, ALPHA_LABEL);
        ItemMetadata.of(alpha, item).set(LAST_SEEN, Long.MAX_VALUE);
        ItemMetadata.of(beta, item).set(LABEL, BETA_LABEL);
        ItemMetadata.of(beta, item).set(ACCOUNT_KEY, ACCOUNT);
        item.getModData().rawset(FOREIGN_KEY, FOREIGN_VALUE);
    }

    private static void assertMetadata(InventoryItem item, PluginData alpha, PluginData beta) {
        assertThat(ItemMetadata.of(alpha, item).get(LABEL, "missing")).isEqualTo(ALPHA_LABEL);
        assertThat(ItemMetadata.of(alpha, item).get(LAST_SEEN, -1L)).isEqualTo(Long.MAX_VALUE);
        assertThat(ItemMetadata.of(beta, item).get(LABEL, "missing")).isEqualTo(BETA_LABEL);
        assertThat(ItemMetadata.of(beta, item).get(ACCOUNT_KEY, null)).isEqualTo(ACCOUNT);
        assertThat(item.getModData().rawget(FOREIGN_KEY)).isEqualTo(FOREIGN_VALUE);
    }

    private static PluginData plugin(String id) {
        PluginData owner = mock(PluginData.class);
        when(owner.id()).thenReturn(id);
        return owner;
    }

    private static InventoryItem item(String module, String name, int id) {
        InventoryItem item = new InventoryItem(module, name, name, new Item());
        item.setID(id);
        return item;
    }
}
