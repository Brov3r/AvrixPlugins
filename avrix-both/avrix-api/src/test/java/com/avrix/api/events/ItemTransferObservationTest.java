package com.avrix.api.events;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.network.fields.ContainerID;
import zombie.network.fields.ContainerID.ContainerType;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ItemTransferObservationTest {
    private static final int ITEM_ID = 17;
    private static final String ITEM_TYPE = "Base.Hammer";

    private final IsoPlayer player = mock(IsoPlayer.class);
    private final InventoryItem item = mock(InventoryItem.class);
    private final ItemContainer source = mock(ItemContainer.class);
    private final ItemContainer destination = mock(ItemContainer.class);
    private final ContainerID sourceId = mock(ContainerID.class);
    private final ContainerID destinationId = mock(ContainerID.class);
    private final ArrayList<InventoryItem> sourceItems = new ArrayList<>();
    private final ArrayList<InventoryItem> destinationItems = new ArrayList<>();
    private final List<ItemTransferEvent> transfers = new ArrayList<>();
    private final Object listener = new Object() {
        @SubscribeEvent(AvrixEvents.ITEM_TRANSFERRED)
        void onTransfer(ItemTransferEvent event) {
            transfers.add(event);
        }
    };

    @BeforeEach
    void setUpAResolvedTransfer() {
        when(item.getID()).thenReturn(ITEM_ID);
        when(item.getFullType()).thenReturn(ITEM_TYPE);
        sourceItems.add(item);
        when(source.getItems()).thenReturn(sourceItems);
        when(source.getItemWithID(ITEM_ID)).thenAnswer(
                invocation -> sourceItems.isEmpty() ? null : sourceItems.getFirst()
        );
        when(destination.getItemWithID(ITEM_ID)).thenAnswer(
                invocation -> destinationItems.isEmpty() ? null : destinationItems.getFirst()
        );
        when(sourceId.getContainer()).thenReturn(source);
        when(sourceId.getContainerType()).thenReturn(ContainerType.ObjectContainer);
        when(destinationId.getContainer()).thenReturn(destination);
        when(destinationId.getContainerType()).thenReturn(ContainerType.PlayerInventory);
        EventManager.register(listener);
    }

    @AfterEach
    void unregister() {
        EventManager.unregister(listener);
    }

    @Test
    void publishesOnlyAfterTheOriginalItemLeavesItsSource() {
        ItemTransferObservation transfer = capture(ITEM_ID);
        assertThat(transfer.isNewInsertion(destination, item)).isTrue();
        placeInDestination(transfer);
        transfer.publishCompleted();
        assertThat(transfers).isEmpty();

        sourceItems.clear();
        transfer.publishCompleted();

        assertThat(transfers).containsExactly(new ItemTransferEvent(
                player, ITEM_ID, ITEM_TYPE,
                new ItemTransferEvent.Endpoint(ContainerType.ObjectContainer, source, null),
                new ItemTransferEvent.Endpoint(ContainerType.PlayerInventory, destination, null)
        ));
    }

    @Test
    void doesNotAttributeAnInsertionAlreadyCommittedByANestedTransfer() {
        ItemTransferObservation outer = capture(ITEM_ID);
        ItemTransferObservation inner = capture(ITEM_ID);
        assertThat(inner.isNewInsertion(destination, item)).isTrue();
        sourceItems.clear();
        placeInDestination(inner);
        inner.publishCompleted();

        assertThat(outer.isNewInsertion(destination, item)).isFalse();
        outer.publishCompleted();
        assertThat(transfers).hasSize(1);
    }

    @Test
    void ignoresTheSameContainerAndAnInsertReturningADifferentInstance() {
        when(destinationId.getContainer()).thenReturn(source);
        assertThat(capture(ITEM_ID)).isNull();
        when(destinationId.getContainer()).thenReturn(destination);

        ItemTransferObservation transfer = capture(ITEM_ID);
        assertThat(transfer.isNewInsertion(destination, item)).isTrue();
        sourceItems.clear();
        InventoryItem replacement = mock(InventoryItem.class);
        destinationItems.add(replacement);
        transfer.recordInsertion(replacement);
        transfer.publishCompleted();

        assertThat(transfers).isEmpty();
    }

    @Test
    void verifiesWorldPickupAgainstTheOriginalSquareEvenAfterTheSourceIdIsCleared() {
        IsoGridSquare square = mock(IsoGridSquare.class);
        IsoWorldInventoryObject worldItem = mock(IsoWorldInventoryObject.class);
        ArrayList<IsoWorldInventoryObject> worldItems = new ArrayList<>(List.of(worldItem));
        when(item.getWorldItem()).thenReturn(worldItem);
        when(worldItem.getItem()).thenReturn(item);
        when(worldItem.getSquare()).thenReturn(square);
        when(square.getWorldObjects()).thenReturn(worldItems);
        when(sourceId.getContainerType()).thenReturn(ContainerType.WorldObject);
        ItemTransferObservation transfer = capture(-1);
        assertThat(transfer.isNewInsertion(destination, item)).isTrue();
        placeInDestination(transfer);
        when(sourceId.getContainer()).thenReturn(null);
        when(item.getWorldItem()).thenReturn(null);
        transfer.publishCompleted();
        assertThat(transfers).isEmpty();

        worldItems.clear();
        transfer.publishCompleted();

        assertThat(transfers).singleElement().satisfies(event -> assertThat(event.source())
                .isEqualTo(new ItemTransferEvent.Endpoint(ContainerType.WorldObject, null, square)));
    }

    @Test
    void requiresARegisteredWorldItemForAGroundDestination() {
        IsoGridSquare square = mock(IsoGridSquare.class);
        ArrayList<IsoWorldInventoryObject> worldItems = new ArrayList<>();
        when(destination.getSourceGrid()).thenReturn(square);
        when(destinationId.getContainerType()).thenReturn(ContainerType.Floor);
        when(square.getWorldObjects()).thenReturn(worldItems);
        ItemTransferObservation transfer = capture(ITEM_ID);
        assertThat(transfer.isNewInsertion(destination, item)).isTrue();
        sourceItems.clear();
        placeInDestination(transfer);
        transfer.publishCompleted();
        assertThat(transfers).isEmpty();

        IsoWorldInventoryObject worldItem = mock(IsoWorldInventoryObject.class);
        when(item.getWorldItem()).thenReturn(worldItem);
        when(worldItem.getItem()).thenReturn(item);
        when(worldItem.getSquare()).thenReturn(square);
        worldItems.add(worldItem);
        transfer.publishCompleted();

        assertThat(transfers).singleElement().satisfies(event -> assertThat(event.destination())
                .isEqualTo(new ItemTransferEvent.Endpoint(ContainerType.Floor, null, square)));
    }

    @Test
    void ignoresTheTemporaryContainerForALooseWorldDestination() {
        IsoWorldInventoryObject looseWorldItem = mock(IsoWorldInventoryObject.class);
        InventoryItem looseItem = mock(InventoryItem.class);
        when(looseWorldItem.getItem()).thenReturn(looseItem);
        when(destinationId.getContainerType()).thenReturn(ContainerType.WorldObject);
        when(destinationId.getObject()).thenReturn(looseWorldItem);

        assertThat(capture(ITEM_ID)).isNull();
    }

    private ItemTransferObservation capture(int entryItemId) {
        return ItemTransferObservation.capture(player, entryItemId, sourceId, destinationId, item);
    }

    private void placeInDestination(ItemTransferObservation transfer) {
        destinationItems.add(item);
        when(item.getContainer()).thenReturn(destination);
        transfer.recordInsertion(item);
    }
}
