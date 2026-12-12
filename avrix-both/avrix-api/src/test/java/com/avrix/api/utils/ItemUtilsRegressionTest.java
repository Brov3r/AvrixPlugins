package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import zombie.characters.AttachedItems.AttachedItems;
import zombie.characters.AttachedItems.AttachedLocationGroup;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.fields.ContainerID.ContainerType;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.RemoveInventoryItemFromContainerPacket;
import zombie.scripting.objects.Item;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemUtilsRegressionTest {
    private static final String HAMMER = "Base.Hammer";
    private static final short ONLINE_ID = 102;
    private static final long GUID = 1002L;

    private boolean previousServer;
    private boolean previousClient;
    private IsoPlayer previousPlayer;
    private UdpEngine previousEngine;
    private IsoCell previousCell;
    private IsoPlayer onlinePlayer;
    private MockedStatic<Translator> translations;

    @BeforeEach
    void setUp() {
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousEngine = GameServer.udpEngine;
        previousPlayer = GameServer.IDToPlayerMap.get(ONLINE_ID);
        previousCell = IsoWorld.instance.currentCell;
        GameServer.server = false;
        GameClient.client = false;
        GameServer.udpEngine = null;
        IsoWorld.instance.currentCell = null;
        translations = mockStatic(Translator.class);
    }

    @AfterEach
    void tearDown() {
        translations.close();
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
    void addsNormalizedTypesAndDoesNotCountADuplicateIdOrAnUnknownItemAsAnInsertion() {
        ItemContainer container = new ItemContainer();
        InventoryItem first = item("Base", "Hammer", 17);
        InventoryItem duplicate = item("Base", "Hammer", 17);
        InventoryItem second = item("Base", "Hammer", 18);

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(HAMMER)).thenReturn(first, duplicate, second);

            assertThat(ItemUtils.addItem(container, " \t" + HAMMER + " ", 3)).containsExactly(first);
            assertThat(ItemUtils.addItem(container, " \t" + HAMMER + " ")).isSameAs(second);
            assertThat(ItemUtils.addItem(container, "Base.Unknown")).isNull();
        }

        assertThat(container.getItems()).containsExactly(first, second);
        assertThat(first.getContainer()).isSameAs(container);
        assertThat(second.getContainer()).isSameAs(container);
        assertThat(duplicate.getContainer()).isNull();
        assertThat(ItemUtils.countItem(container, " " + HAMMER)).isEqualTo(2);
    }

    @Test
    void removesActualInstancesWithoutConsumingUsesOrRemovingAnItemFromAnotherModule() {
        ItemContainer container = new ItemContainer();
        InventoryItem first = item("Base", "Hammer", 17);
        InventoryItem second = item("Base", "Hammer", 18);
        InventoryItem third = item("Base", "Hammer", 19);
        InventoryItem other = item("Mod", "Hammer", 20);
        first.setCurrentUses(5);
        for (InventoryItem item : List.of(first, other, second, third)) {
            container.AddItem(item);
        }

        assertThat(ItemUtils.removeItem(container, " " + HAMMER + " ", 1)).isEqualTo(1);
        assertThat(container.getItems()).containsExactly(other, second, third);
        assertThat(first.getContainer()).isNull();
        assertThat(first.getCurrentUses()).isEqualTo(5);

        assertThat(ItemUtils.removeItem(container, HAMMER, 0)).isEqualTo(2);
        assertThat(container.getItems()).containsExactly(other);
        assertThat(second.getContainer()).isNull();
        assertThat(third.getContainer()).isNull();
        assertThat(ItemUtils.removeItem(container, HAMMER, 25)).isZero();
    }

    @Test
    void mutatesTheOwnersInventoryOnlyWhileConnectedAndSendsOnlyTheRemovedIds() {
        GameServer.server = true;
        onlinePlayer = mock(IsoPlayer.class);
        ItemContainer inventory = new ItemContainer("inventory", null, onlinePlayer);
        when(onlinePlayer.getInventory()).thenReturn(inventory);
        when(onlinePlayer.getOnlineID()).thenReturn(ONLINE_ID);
        GameServer.IDToPlayerMap.put(ONLINE_ID, onlinePlayer);
        GameServer.PlayerToAddressMap.put(onlinePlayer, GUID);
        InventoryItem first = item("Base", "Hammer", 17);
        InventoryItem second = item("Base", "Hammer", 18);
        inventory.AddItem(first);
        inventory.AddItem(second);
        UdpEngine engine = mock(UdpEngine.class);
        GameServer.udpEngine = engine;

        assertThat(ItemUtils.removeItem(onlinePlayer, HAMMER, 0)).isZero();
        assertThat(inventory.getItems()).containsExactly(first, second);

        UdpConnection owner = mock(UdpConnection.class);
        when(engine.getActiveConnection(GUID)).thenReturn(owner);
        when(owner.hasPlayer(onlinePlayer)).thenReturn(true);
        when(owner.isFullyConnected()).thenReturn(true);
        AttachedItems attachments = new AttachedItems(new AttachedLocationGroup("test"));
        when(onlinePlayer.getAttachedItems()).thenReturn(attachments);
        when(onlinePlayer.isEquippedClothing(first)).thenReturn(true);
        ByteBuffer bytes = captureRemoval(owner);

        assertThat(ItemUtils.removeItem(onlinePlayer, HAMMER, 0)).isEqualTo(2);
        assertThat(inventory.getItems()).isEmpty();
        verify(onlinePlayer).removeWornItem(first, false);
        verify(onlinePlayer).removeFromHands(first);
        verify(onlinePlayer).removeFromHands(second);
        ByteBufferReader reader = removalPayload(bytes);
        assertThat(reader.getEnum(ContainerType.class)).isEqualTo(ContainerType.PlayerInventory);
        assertThat(reader.getShort()).isEqualTo(ONLINE_ID);
        assertRemovedIds(reader, (short) 2, 17, 18);
    }

    @Test
    void routesWorldContainerRemovalToRelevantConnectionsAndUsesTheCurrentObjectIndex() {
        GameServer.server = true;
        UdpEngine engine = mock(UdpEngine.class);
        GameServer.udpEngine = engine;
        UdpConnection nearby = mock(UdpConnection.class);
        UdpConnection farAway = mock(UdpConnection.class);
        when(nearby.isFullyConnected()).thenReturn(true);
        when(nearby.isRelevantTo(120.0f, 130.0f)).thenReturn(true);
        when(farAway.isFullyConnected()).thenReturn(true);
        setConnections(engine, List.of(nearby, farAway));
        ByteBuffer bytes = captureRemoval(nearby);

        IsoGridSquare square = mock(IsoGridSquare.class);
        when(square.getX()).thenReturn(120);
        when(square.getY()).thenReturn(130);
        IsoObject crate = new IsoObject();
        crate.setSquare(square);
        when(square.getObjects()).thenReturn(List.of(new IsoObject(), crate));
        ItemContainer inventory = new ItemContainer("crate", square, crate);
        crate.setContainer(inventory);
        inventory.AddItem(item("Base", "Hammer", 44));
        IsoCell cell = mock(IsoCell.class);
        IsoWorld.instance.currentCell = cell;
        when(cell.getGridSquare(120, 130, 0)).thenReturn(square);

        assertThat(ItemUtils.removeItem(inventory, HAMMER, 1)).isEqualTo(1);
        assertThat(inventory.getItems()).isEmpty();
        verify(square).flagForHotSave();
        verify(farAway, never()).startPacket();
        ByteBufferReader reader = removalPayload(bytes);
        assertThat(reader.getEnum(ContainerType.class)).isEqualTo(ContainerType.ObjectContainer);
        assertThat(reader.getInt()).isEqualTo(120);
        assertThat(reader.getInt()).isEqualTo(130);
        assertThat(reader.getByte()).isZero();
        assertThat(reader.getShort()).isEqualTo((short) 1);
        assertThat(reader.getShort()).isZero();
        assertRemovedIds(reader, (short) 1, 44);
    }

    @Test
    void givesOneRegisteredInstanceAndSubmitsItOnlyToTheInventoryOwner() {
        GameServer.server = true;
        onlinePlayer = mock(IsoPlayer.class);
        ItemContainer inventory = new ItemContainer("inventory", null, onlinePlayer);
        when(onlinePlayer.getInventory()).thenReturn(inventory);
        when(onlinePlayer.getOnlineID()).thenReturn(ONLINE_ID);
        GameServer.IDToPlayerMap.put(ONLINE_ID, onlinePlayer);
        GameServer.PlayerToAddressMap.put(onlinePlayer, GUID);
        UdpEngine engine = mock(UdpEngine.class);
        GameServer.udpEngine = engine;
        UdpConnection owner = mock(UdpConnection.class);
        when(engine.getActiveConnection(GUID)).thenReturn(owner);
        when(owner.hasPlayer(onlinePlayer)).thenReturn(true);
        when(owner.isFullyConnected()).thenReturn(true);
        InventoryItem spawned = item("Base", "Hammer", 46);
        Item script = mock(Item.class);
        when(script.getFullName()).thenReturn(HAMMER);
        when(script.getRegistry_id()).thenReturn((short) 12);
        spawned.setRegistry_id(script);

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class);
             MockedStatic<INetworkPacket> packets = mockStatic(INetworkPacket.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(HAMMER)).thenReturn(spawned);

            assertThat(ItemUtils.addItem(onlinePlayer, HAMMER)).isSameAs(spawned);
            assertThat(inventory.getItems()).containsExactly(spawned);
            assertThat(spawned.getID()).isEqualTo(46);
            packets.verify(() ->
                    INetworkPacket.send(owner, PacketType.AddInventoryItemToContainer, inventory, spawned));
            packets.verifyNoMoreInteractions();
        }
    }

    private static InventoryItem item(String module, String name, int id) {
        InventoryItem item = new InventoryItem(module, name, name, new Item());
        item.setID(id);
        return item;
    }

    private static ByteBuffer captureRemoval(UdpConnection connection) {
        ByteBuffer bytes = ByteBuffer.allocate(256);
        when(connection.startPacket()).thenReturn(new ByteBufferWriter(bytes));
        when(connection.getPacket(PacketType.RemoveInventoryItemFromContainer))
                .thenReturn(new RemoveInventoryItemFromContainerPacket());
        return bytes;
    }

    private static ByteBufferReader removalPayload(ByteBuffer bytes) {
        ByteBufferReader reader = new ByteBufferReader(bytes.asReadOnlyBuffer().flip());
        assertThat(Byte.toUnsignedInt(reader.getByte())).isEqualTo(134);
        assertThat(reader.getShort()).isEqualTo(PacketType.RemoveInventoryItemFromContainer.getId());
        return reader;
    }

    private static void assertRemovedIds(ByteBufferReader reader, short count, int... ids) {
        assertThat(reader.getShort()).isEqualTo(count);
        for (int id : ids) {
            assertThat(reader.getInt()).isEqualTo(id);
        }
        assertThat(reader.bb.hasRemaining()).isFalse();
    }

    private static void setConnections(UdpEngine engine, List<UdpConnection> connections) {
        try {
            var field = UdpEngine.class.getDeclaredField("connections");
            field.setAccessible(true);
            field.set(engine, new ArrayList<>(connections));
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }
}
