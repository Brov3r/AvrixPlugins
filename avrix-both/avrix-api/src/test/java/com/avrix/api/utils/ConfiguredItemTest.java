package com.avrix.api.utils;

import com.avrix.api.data.DataKey;
import com.avrix.api.data.ItemMetadata;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import se.krka.kahlua.j2se.J2SEPlatform;
import zombie.Lua.LuaManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.packets.INetworkPacket;
import zombie.scripting.objects.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/**
 * Verifies configured item insertion with the real server packet fixtures from
 * {@link ItemUtilsRegressionTest} and a mocked network.
 */
class ConfiguredItemTest {
    private static final String HAMMER = "Base.Hammer";
    private static final short ONLINE_ID = 102;
    private static final long GUID = 1002L;

    private boolean previousServer;
    private boolean previousClient;
    private IsoPlayer previousPlayer;
    private UdpEngine previousEngine;
    private IsoCell previousCell;
    private J2SEPlatform previousPlatform;
    private MockedStatic<Translator> translations;
    private IsoPlayer onlinePlayer;
    private UdpConnection owner;
    private PluginData plugin;

    @BeforeEach
    void setUp() {
        previousPlatform = LuaManager.platform;
        LuaManager.platform = new J2SEPlatform();
        translations = mockStatic(Translator.class);
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousEngine = GameServer.udpEngine;
        previousPlayer = GameServer.IDToPlayerMap.get(ONLINE_ID);
        previousCell = IsoWorld.instance.currentCell;
        GameServer.server = false;
        GameClient.client = false;
        GameServer.udpEngine = null;
        IsoWorld.instance.currentCell = null;
        plugin = mock(PluginData.class);
        when(plugin.id()).thenReturn("configured-item-test");
    }

    @AfterEach
    void tearDown() {
        translations.close();
        LuaManager.platform = previousPlatform;
        if (onlinePlayer != null) {
            GameServer.PlayerToAddressMap.remove(onlinePlayer);
        }
        if (previousPlayer == null) {
            GameServer.IDToPlayerMap.remove(ONLINE_ID);
        } else {
            GameServer.IDToPlayerMap.put(ONLINE_ID, previousPlayer);
        }
        IsoWorld.instance.currentCell = previousCell;
        GameServer.udpEngine = previousEngine;
        GameServer.server = previousServer;
        GameClient.client = previousClient;
    }

    @Test
    void configuresTheItemBeforeItIsInsertedAndTheMetadataIsVisibleWhenThePacketIsSent() {
        ItemContainer inventory = connectOnlineInventory();
        Item script = registeredScript();
        InventoryItem spawned = item("Base", "Hammer", 46);
        spawned.setRegistry_id(script);
        DataKey<String> tag = DataKey.of("configured-item.tag", String.class);
        AtomicInteger callbackCalls = new AtomicInteger();
        List<Boolean> alreadyInserted = new ArrayList<>();
        List<String> metadataAtSend = new ArrayList<>();

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class);
             MockedStatic<INetworkPacket> packets = mockStatic(INetworkPacket.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(HAMMER)).thenReturn(spawned);
            packets.when(() -> INetworkPacket.send(owner, PacketType.AddInventoryItemToContainer, inventory, spawned))
                    .thenAnswer(invocation -> {
                        metadataAtSend.add(ItemMetadata.of(plugin, spawned).get(tag, "missing"));
                        return null;
                    });

            List<InventoryItem> added = ItemUtils.addItem(onlinePlayer, HAMMER, 1, item -> {
                callbackCalls.incrementAndGet();
                alreadyInserted.add(item.getContainer() != null || inventory.getItems().contains(item));
                ItemMetadata.of(plugin, item).set(tag, "configured");
            });

            assertThat(callbackCalls).hasValue(1);
            assertThat(alreadyInserted).containsExactly(false);
            assertThat(metadataAtSend).containsExactly("configured");
            assertThat(added).containsExactly(spawned);
            assertThat(inventory.getItems()).containsExactly(spawned);
            assertThat(spawned.getContainer()).isSameAs(inventory);
            assertThat(ItemMetadata.of(plugin, spawned).get(tag, "missing")).isEqualTo("configured");
            packets.verify(() ->
                    INetworkPacket.send(owner, PacketType.AddInventoryItemToContainer, inventory, spawned));
        }
    }

    @Test
    void aCallbackFailureBeforeTheSecondInsertionKeepsOnlyTheFirstItemAndSendsNoPacketForTheFailingItem() {
        ItemContainer inventory = connectOnlineInventory();
        Item script = registeredScript();
        InventoryItem first = item("Base", "Hammer", 17);
        first.setRegistry_id(script);
        InventoryItem failing = item("Base", "Hammer", 18);
        failing.setRegistry_id(script);
        RuntimeException failure = new RuntimeException("configure failed");
        AtomicInteger callbackCalls = new AtomicInteger();

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class);
             MockedStatic<INetworkPacket> packets = mockStatic(INetworkPacket.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(HAMMER)).thenReturn(first, failing);

            assertThatThrownBy(() -> ItemUtils.addItem(inventory, HAMMER, 2, item -> {
                callbackCalls.incrementAndGet();
                if (item == failing) {
                    throw failure;
                }
            })).isSameAs(failure);

            assertThat(callbackCalls).hasValue(2);
            assertThat(inventory.getItems()).containsExactly(first);
            assertThat(first.getContainer()).isSameAs(inventory);
            assertThat(failing.getContainer()).isNull();
            packets.verify(() ->
                    INetworkPacket.send(owner, PacketType.AddInventoryItemToContainer, inventory, first));
            packets.verify(() ->
                    INetworkPacket.send(owner, PacketType.AddInventoryItemToContainer, inventory, failing), never());
        }
    }

    @Test
    void aDeniedActorNeitherCallsTheCallbackNorCreatesAnItem() {
        IsoPlayer actor = mock(IsoPlayer.class);
        IsoPlayer target = mock(IsoPlayer.class);
        AtomicInteger callbackCalls = new AtomicInteger();

        try (MockedStatic<PermissionsManager> permissions = mockStatic(PermissionsManager.class);
             MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            permissions.when(() -> PermissionsManager.hasCapability(actor, Capability.AddItem)).thenReturn(false);

            List<InventoryItem> added = ItemUtils.addItem(actor, target, HAMMER, 3,
                    item -> callbackCalls.incrementAndGet());

            assertThat(added).isEmpty();
            assertThat(callbackCalls).hasValue(0);
            scripts.verify(() -> InventoryItemFactory.CreateItem(HAMMER), never());
        }
    }

    /**
     * Connects a mock online player whose inventory is a valid server-side insertion target.
     *
     * @return the connected player's inventory container
     */
    private ItemContainer connectOnlineInventory() {
        GameServer.server = true;
        onlinePlayer = mock(IsoPlayer.class);
        ItemContainer inventory = new ItemContainer("inventory", null, onlinePlayer);
        when(onlinePlayer.getInventory()).thenReturn(inventory);
        when(onlinePlayer.getOnlineID()).thenReturn(ONLINE_ID);
        GameServer.IDToPlayerMap.put(ONLINE_ID, onlinePlayer);
        GameServer.PlayerToAddressMap.put(onlinePlayer, GUID);
        UdpEngine engine = mock(UdpEngine.class);
        GameServer.udpEngine = engine;
        owner = mock(UdpConnection.class);
        when(engine.getActiveConnection(GUID)).thenReturn(owner);
        when(owner.hasPlayer(onlinePlayer)).thenReturn(true);
        when(owner.isFullyConnected()).thenReturn(true);
        return inventory;
    }

    private static Item registeredScript() {
        Item script = mock(Item.class);
        when(script.getFullName()).thenReturn(HAMMER);
        when(script.getRegistry_id()).thenReturn((short) 12);
        return script;
    }

    private static InventoryItem item(String module, String name, int id) {
        InventoryItem item = new InventoryItem(module, name, name, new Item());
        item.setID(id);
        return item;
    }
}
