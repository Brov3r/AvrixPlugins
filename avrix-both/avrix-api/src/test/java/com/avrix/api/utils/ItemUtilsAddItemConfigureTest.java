package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Food;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.scripting.objects.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemUtilsAddItemConfigureTest {
    private static final String HAMMER = "Base.Hammer";
    private static final String SOUP = "Base.Soup";
    private static final float TEMPERATURE = 21.5f;

    private boolean previousServer;
    private boolean previousClient;
    private IsoCell previousCell;
    private MockedStatic<Translator> translations;

    @BeforeEach
    void setUp() {
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousCell = IsoWorld.instance.currentCell;
        GameServer.server = false;
        GameClient.client = false;
        IsoWorld.instance.currentCell = null;
        translations = mockStatic(Translator.class);
    }

    @AfterEach
    void tearDown() {
        translations.close();
        IsoWorld.instance.currentCell = previousCell;
        GameServer.server = previousServer;
        GameClient.client = previousClient;
    }

    @Test
    void configuresEachInitialisedItemOnceBeforeInsertion() {
        ItemContainer container = spy(new ItemContainer());
        doReturn(TEMPERATURE).when(container).getTemperature();
        Food first = food(51);
        Food second = food(52);
        List<InventoryItem> configured = new ArrayList<>();
        List<List<InventoryItem>> visibleDuringConfiguration = new ArrayList<>();

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(SOUP)).thenReturn(first, second);

            List<InventoryItem> added = ItemUtils.addItem(container, SOUP, 2, item -> {
                configured.add(item);
                visibleDuringConfiguration.add(List.copyOf(container.getItems()));
                assertThat(((Food) item).getHeat()).isEqualTo(TEMPERATURE);
            });

            assertThat(added).containsExactly(first, second);
        }

        assertThat(configured).containsExactly(first, second);
        assertThat(visibleDuringConfiguration).containsExactly(List.of(), List.of(first));
        assertThat(container.getItems()).containsExactly(first, second);
    }

    @Test
    void doesNotConfigureAnItemThatCannotBeCreated() {
        ItemContainer container = new ItemContainer();
        AtomicInteger calls = new AtomicInteger();

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem("Base.Unknown")).thenReturn(null);

            assertThat(ItemUtils.addItem(container, "Base.Unknown", 3, item -> calls.incrementAndGet())).isEmpty();
        }

        assertThat(calls).hasValue(0);
        assertThat(container.getItems()).isEmpty();
    }

    @Test
    void propagatesCallbackFailureAndStillMarksEarlierInsertions() {
        IsoGridSquare square = mock(IsoGridSquare.class);
        IsoObject crate = new IsoObject();
        crate.setSquare(square);
        ItemContainer container = new ItemContainer("crate", square, crate);
        crate.setContainer(container);
        InventoryItem first = item("Base", "Hammer", 61);
        InventoryItem rejected = item("Base", "Hammer", 62);
        List<InventoryItem> configured = new ArrayList<>();

        try (MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            scripts.when(() -> InventoryItemFactory.CreateItem(HAMMER)).thenReturn(first, rejected);

            assertThatThrownBy(() -> ItemUtils.addItem(container, HAMMER, 2, item -> {
                configured.add(item);
                if (item == rejected) {
                    throw new IllegalStateException("rejected by callback");
                }
            }))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("rejected by callback");
        }

        assertThat(configured).containsExactly(first, rejected);
        assertThat(container.getItems()).containsExactly(first);
        assertThat(container.isExplored()).isTrue();
        verify(square).flagForHotSave();
    }

    @Test
    void rejectsMissingConfigurationCallback() {
        ItemContainer container = new ItemContainer();
        IsoPlayer player = mock(IsoPlayer.class);

        assertThatThrownBy(() -> ItemUtils.addItem(container, HAMMER, 1, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ItemUtils.addItem(player, HAMMER, 1, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ItemUtils.addItem(player, player, HAMMER, 1, null))
                .isInstanceOf(NullPointerException.class);
        assertThat(container.getItems()).isEmpty();
    }

    @Test
    void addsConfiguredItemsThroughTheActorOverloadWhenAllowed() {
        ItemContainer inventory = new ItemContainer();
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.isLocalPlayer()).thenReturn(true);
        List<InventoryItem> configured = new ArrayList<>();

        IsoPlayer actor = mock(IsoPlayer.class);
        InventoryItem spawned = item("Base", "Hammer", 71);
        try (MockedStatic<PermissionsManager> permissions = mockStatic(PermissionsManager.class);
             MockedStatic<InventoryItemFactory> scripts = mockStatic(InventoryItemFactory.class)) {
            permissions.when(() -> PermissionsManager.hasCapability(actor, Capability.AddItem)).thenReturn(true);
            scripts.when(() -> InventoryItemFactory.CreateItem(HAMMER)).thenReturn(spawned);

            assertThat(ItemUtils.addItem(actor, player, HAMMER, 1, configured::add)).containsExactly(spawned);
        }

        assertThat(configured).containsExactly(spawned);
        assertThat(inventory.getItems()).containsExactly(spawned);
    }

    private static Food food(int id) {
        Food food = new Food("Base", "Soup", "Soup", new Item());
        food.setID(id);
        return food;
    }

    private static InventoryItem item(String module, String name, int id) {
        InventoryItem item = new InventoryItem(module, name, name, new Item());
        item.setID(id);
        return item;
    }
}
