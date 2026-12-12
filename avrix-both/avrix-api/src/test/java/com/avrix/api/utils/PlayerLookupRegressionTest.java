package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;
import zombie.network.GameServer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlayerLookupRegressionTest {

    private boolean previousServer;
    private Thread previousServerThread;
    private List<IsoPlayer> previousPlayers;
    private Map<Short, IsoPlayer> previousIndex;

    @BeforeEach
    void setUp() {
        previousServer = GameServer.server;
        previousServerThread = GameServer.mainThread;
        previousPlayers = new ArrayList<>(GameServer.Players);
        previousIndex = new HashMap<>(GameServer.IDToPlayerMap);
        GameServer.Players.clear();
        GameServer.IDToPlayerMap.clear();
        GameServer.mainThread = Thread.currentThread();
        GameServer.server = true;
    }

    @AfterEach
    void tearDown() {
        GameServer.server = previousServer;
        GameServer.mainThread = previousServerThread;
        GameServer.Players.clear();
        GameServer.Players.addAll(previousPlayers);
        GameServer.IDToPlayerMap.clear();
        GameServer.IDToPlayerMap.putAll(previousIndex);
    }

    @Test
    void prefersExactAccountSpellingAndRejectsAnAmbiguousFoldedName() {
        IsoPlayer upper = player("Survivor", (short) 1);
        IsoPlayer lower = player("survivor", (short) 2);
        GameServer.Players.addAll(List.of(upper, lower));

        assertThat(PlayerLookupUtils.getPlayerByUsername(" survivor ")).containsSame(lower);
        assertThat(PlayerLookupUtils.getPlayerByUsername("Survivor")).containsSame(upper);
        assertThat(PlayerLookupUtils.getPlayerByUsername("SURVIVOR")).isEmpty();
        assertThat(PlayerLookupUtils.isOnline(player("SURVIVOR", (short) 3))).isFalse();
    }

    @Test
    void appliesExactPrecedenceToUnicodeAccountsWithoutLosingUniqueCaseInsensitiveMatches() {
        IsoPlayer dotted = player("İpek", (short) 1);
        IsoPlayer undotted = player("Ipek", (short) 2);
        IsoPlayer accented = player("Élodie", (short) 3);
        GameServer.Players.addAll(List.of(dotted, undotted, accented));

        assertThat(PlayerLookupUtils.getPlayerByUsername("Ipek")).containsSame(undotted);
        assertThat(PlayerLookupUtils.getPlayerByUsername("ipek")).isEmpty();
        assertThat(PlayerLookupUtils.getPlayerByUsername("élodie")).containsSame(accented);
    }

    @Test
    void preservesRosterOrderAndTakesDetachedSnapshotsBeforeTheRosterChanges() {
        IsoPlayer first = player("Alison", (short) 1);
        IsoPlayer second = player("Alice", (short) 2);
        GameServer.Players.add(null);
        GameServer.Players.add(first);
        GameServer.Players.add(second);

        List<IsoPlayer> snapshot = PlayerLookupUtils.getOnlinePlayers();
        List<IsoPlayer> matches = PlayerLookupUtils.getPlayersByUsernamePart(" ALI ");
        assertThat(PlayerLookupUtils.getOnlinePlayerCount()).isEqualTo(2);
        assertThat(PlayerLookupUtils.getPlayerByUsernamePart(" ALI ")).containsSame(first);

        GameServer.Players.remove(first);

        assertThat(snapshot).containsExactly(first, second).isUnmodifiable();
        assertThat(matches).containsExactly(first, second).isUnmodifiable();
        assertThat(PlayerLookupUtils.getPlayerByUsernamePart("ali")).containsSame(second);
    }

    @Test
    void checksForRosterMembershipAndCurrentIdsBeforeTrustingTheIndex() {
        short id = 19;
        IsoPlayer disconnected = player("Disconnected", id);
        IsoPlayer connected = player("Connected", id);
        GameServer.Players.add(connected);
        GameServer.IDToPlayerMap.put(id, disconnected);

        assertThat(PlayerLookupUtils.getPlayerByOnlineId(id)).containsSame(connected);

        GameServer.IDToPlayerMap.put(id, connected);
        assertThat(PlayerLookupUtils.getPlayerByOnlineId(id)).containsSame(connected);

        short newId = 20;
        when(connected.getOnlineID()).thenReturn(newId);
        assertThat(PlayerLookupUtils.getPlayerByOnlineId(id)).isEmpty();
        assertThat(PlayerLookupUtils.getPlayerByOnlineId(newId)).containsSame(connected);
    }

    private static IsoPlayer player(String username, short onlineId) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(username);
        when(player.getOnlineID()).thenReturn(onlineId);
        return player;
    }
}
