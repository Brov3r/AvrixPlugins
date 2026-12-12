package com.avrix.api.events;

import com.avrix.api.scheduler.SchedulerRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.Faction;
import zombie.core.random.RandStandard;
import zombie.iso.areas.SafeHouse;
import zombie.network.GameClient;
import zombie.network.GameServer;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GroupChangeRegressionTest {
    private final boolean previousClient = GameClient.client;
    private final boolean previousServer = GameServer.server;
    private final boolean previousCoop = GameServer.coop;
    private final List<SafeHouse> previousHouses = new ArrayList<>(SafeHouse.getSafehouseList());
    private final List<Faction> previousFactions = new ArrayList<>(Faction.getFactions());
    private final List<SafehouseChange> safehouseChanges = new ArrayList<>();
    private final List<FactionChange> factionChanges = new ArrayList<>();
    private final Object listener = new Object() {
        @SubscribeEvent(AvrixEvents.SAFEHOUSE_CHANGED)
        void onSafehouseChanged(SafehouseChange change) {
            safehouseChanges.add(change);
        }

        @SubscribeEvent(AvrixEvents.FACTION_CHANGED)
        void onFactionChanged(FactionChange change) {
            factionChanges.add(change);
        }
    };

    @BeforeAll
    static void initializeGameRandomizer() {
        RandStandard.INSTANCE.init();
    }

    @BeforeEach
    void startObservingDedicatedServer() {
        GameClient.client = false;
        GameServer.server = true;
        GameServer.coop = false;
        SafeHouse.getSafehouseList().clear();
        Faction.getFactions().clear();
        EventManager.register(this, listener);
    }

    @AfterEach
    void restoreGameState() {
        EventManager.unregisterAll(this);
        SchedulerRuntime.gameTick();
        SafeHouse.getSafehouseList().clear();
        SafeHouse.getSafehouseList().addAll(previousHouses);
        Faction.getFactions().clear();
        Faction.getFactions().addAll(previousFactions);
        GameServer.server = previousServer;
        GameServer.coop = previousCoop;
        GameClient.client = previousClient;
    }

    @Test
    void groupsSafehouseCreationAndOwnershipChangesIntoImmutableFinalStates() {
        SafeHouse house = new SafeHouse(100, 200, 5, 6, "owner");
        try (SafehouseChanges.Operation change = SafehouseChanges.creating("owner")) {
            SafeHouse.getSafehouseList().add(house);
            SafehouseChanges.added(house);
            house.setTitle("Workshop");
        }
        house.addPlayer("guest");
        try (SafehouseChanges.Operation change = SafehouseChanges.changing(house, "owner")) {
            house.setOwner("guest");
            assertThat(SafehouseChanges.changing(house, null)).isNull();
            house.addPlayer("owner");
        }
        house.setTitle("Later");
        house.getPlayers().clear();

        assertThat(safehouseChanges).isEmpty();
        SchedulerRuntime.gameTick();

        assertThat(safehouseChanges).extracting(SafehouseChange::kind)
                .containsExactly(SafehouseChange.Kind.CREATED, SafehouseChange.Kind.UPDATED);
        assertThat(safehouseChanges.getFirst().current().title()).isEqualTo("Workshop");
        SafehouseChange change = safehouseChanges.getLast();
        assertThat(change.actor()).isEqualTo("owner");
        assertThat(change.previous().owner()).isEqualTo("owner");
        assertThat(change.previous().members()).containsExactly("guest");
        assertThat(change.current().owner()).isEqualTo("guest");
        assertThat(change.current().members()).containsExactly("owner").isUnmodifiable();
        assertThat(change.current().title()).isEqualTo("Workshop");
    }

    @Test
    void expiresOnlyTheRemovedSafehouseAndDefersDeliveryPastTheIterator() {
        SafeHouse expired = new SafeHouse(100, 200, 5, 6, "old");
        SafeHouse retained = new SafeHouse(105, 200, 5, 6, "active");
        SafeHouse.getSafehouseList().addAll(List.of(expired, retained));
        Iterator<SafeHouse> iterator = SafeHouse.getSafehouseList().iterator();
        SafeHouse removed = iterator.next();
        iterator.remove();
        SafehouseChanges.removed(removed, true);

        assertThat(safehouseChanges).isEmpty();
        assertThat(iterator.next()).isSameAs(retained);
        SchedulerRuntime.gameTick();

        assertThat(safehouseChanges).singleElement().satisfies(change -> {
            assertThat(change.kind()).isEqualTo(SafehouseChange.Kind.EXPIRED);
            assertThat(change.previous().onlineId()).isEqualTo(expired.getOnlineID());
            assertThat(change.current()).isNull();
        });
    }

    @Test
    void publishesOneFactionOwnershipDeltaAndIgnoresAnUnchangedSnapshot() {
        Faction faction = new Faction("Pioneers", "owner");
        Faction.getFactions().add(faction);
        faction.addPlayer("guest");
        try (FactionChanges.Operation change = FactionChanges.changing(faction, null)) {
            faction.setTag(faction.getTag());
        }
        try (FactionChanges.Operation change = FactionChanges.changing(faction, null)) {
            faction.setOwner("guest");
            faction.addPlayer("owner");
            faction.setTag("NEW");
        }
        faction.setTag("NEXT");
        faction.getPlayers().clear();
        SchedulerRuntime.gameTick();

        assertThat(factionChanges).singleElement().satisfies(change -> {
            assertThat(change.kind()).isEqualTo(FactionChange.Kind.UPDATED);
            assertThat(change.previous().owner()).isEqualTo("owner");
            assertThat(change.previous().members()).containsExactly("guest");
            assertThat(change.current().owner()).isEqualTo("guest");
            assertThat(change.current().members()).containsExactly("owner").isUnmodifiable();
            assertThat(change.current().tag()).isEqualTo("NEW");
        });
    }

    @Test
    void skipsObservationsInCoopAndWithoutSubscribers() {
        Faction faction = new Faction("Pioneers", "owner");
        Faction.getFactions().add(faction);
        GameServer.coop = true;
        assertThat(FactionChanges.changing(faction, null)).isNull();
        FactionChanges.created(faction, null);
        SchedulerRuntime.gameTick();
        assertThat(factionChanges).isEmpty();

        GameServer.coop = false;
        EventManager.unregisterAll(this);
        assertThat(FactionChanges.changing(faction, null)).isNull();
        assertThat(SafehouseChanges.creating(null)).isNull();
    }
}
