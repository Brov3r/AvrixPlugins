package com.avrix.api.data;

import com.avrix.api.database.Databases;
import com.avrix.api.database.GameAccount;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorldDataTest {

    private static final String WORLD_A = "world-a";
    private static final String WORLD_B = "world-b";
    private static final long TIMEOUT_SECONDS = 10;
    private static final int MISSING = -1;
    private static final String VALUE = "value";

    @TempDir
    Path directory;

    private String previousWorld;
    private PluginData plugin;

    @BeforeEach
    void setUp() {
        previousWorld = Core.gameSaveWorld;
        Core.gameSaveWorld = WORLD_A;
        plugin = pluginData("world-data-plugin", directory.resolve("plugin"));
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            await(Data.closeAsync(plugin));
        } finally {
            try {
                Databases.closeAll(plugin);
            } finally {
                Core.gameSaveWorld = previousWorld;
            }
        }
    }

    @Test
    void isolatesWorldDataAcrossSwitchesAndPluginLifecycle() throws Exception {
        PersistentData worldA = await(Data.loadWorldAsync(plugin));
        worldA.set(VALUE, 41);
        await(worldA.flushAsync());

        Core.gameSaveWorld = WORLD_B;
        PersistentData worldB = await(Data.loadWorldAsync(plugin));
        assertThat(worldB.getInt(VALUE, MISSING)).isEqualTo(MISSING);
        worldB.set(VALUE, 42);
        await(worldB.flushAsync());

        Core.gameSaveWorld = WORLD_A;
        assertThat(await(Data.loadWorldAsync(plugin)).getInt(VALUE, MISSING)).isEqualTo(41);

        await(Data.closeAsync(plugin));
        Databases.closeAll(plugin);

        assertThat(await(Data.loadWorldAsync(plugin)).getInt(VALUE, MISSING)).isEqualTo(41);
        Core.gameSaveWorld = WORLD_B;
        assertThat(await(Data.loadWorldAsync(plugin)).getInt(VALUE, MISSING)).isEqualTo(42);
    }

    @Test
    void keepsWorldPlayerAndFactionScopesIndependentForTheSameSpelling() throws Exception {
        String shared = "Shared";
        Core.gameSaveWorld = shared;
        IsoPlayer player = player(shared);
        Faction faction = faction(shared);

        PersistentData world = await(Data.loadWorldAsync(plugin));
        PersistentData playerData = await(Data.loadPlayerAsync(plugin, player));
        PersistentData factionData = await(Data.loadFactionAsync(plugin, faction));
        world.set(VALUE, 1);
        playerData.set(VALUE, 2);
        factionData.set(VALUE, 3);
        await(world.flushAsync());
        await(playerData.flushAsync());
        await(factionData.flushAsync());

        assertThat(await(Data.loadWorldAsync(plugin)).getInt(VALUE, MISSING)).isEqualTo(1);
        assertThat(await(Data.loadPlayerAsync(plugin, player)).getInt(VALUE, MISSING)).isEqualTo(2);
        assertThat(await(Data.loadFactionAsync(plugin, faction)).getInt(VALUE, MISSING)).isEqualTo(3);
    }

    @Test
    void treatsNonSteamUsernamesAsCaseSensitive() throws Exception {
        IsoPlayer lower = player("survivor");
        IsoPlayer upper = player("Survivor");

        PersistentData lowerData = await(Data.loadPlayerAsync(plugin, "survivor"));
        PersistentData upperData = await(Data.loadPlayerAsync(plugin, upper));
        lowerData.set(VALUE, 1);
        upperData.set(VALUE, 2);
        await(lowerData.flushAsync());
        await(upperData.flushAsync());

        assertThat(await(Data.loadPlayerAsync(plugin, lower)).getInt(VALUE, MISSING)).isEqualTo(1);
        assertThat(await(Data.loadPlayerAsync(plugin, "Survivor")).getInt(VALUE, MISSING)).isEqualTo(2);
        assertThat(await(Data.loadPlayerAsync(plugin, "SURVIVOR")).getInt(VALUE, MISSING))
                .isEqualTo(MISSING);
    }

    @Test
    void capturesWorldAndPlayerAtSubmissionWhenTheSaveChanges() throws Exception {
        IsoPlayer player = player("Captured");
        CompletableFuture<PersistentData> pendingWorld = Data.loadWorldAsync(plugin);
        CompletableFuture<PersistentData> pendingPlayer = Data.loadPlayerAsync(plugin, player);

        Core.gameSaveWorld = WORLD_B;

        PersistentData worldA = await(pendingWorld);
        PersistentData playerA = await(pendingPlayer);
        worldA.set(VALUE, 1);
        playerA.set(VALUE, 2);
        await(worldA.flushAsync());
        await(playerA.flushAsync());

        assertThat(await(Data.loadWorldAsync(plugin)).getInt(VALUE, MISSING)).isEqualTo(MISSING);
        assertThat(await(Data.loadPlayerAsync(plugin, player)).getInt(VALUE, MISSING)).isEqualTo(MISSING);

        Core.gameSaveWorld = WORLD_A;
        assertThat(await(Data.loadWorldAsync(plugin)).getInt(VALUE, MISSING)).isEqualTo(1);
        assertThat(await(Data.loadPlayerAsync(plugin, player)).getInt(VALUE, MISSING)).isEqualTo(2);
    }

    @Test
    void rejectsBlankCurrentWorldBeforeTouchingTheStore() throws Exception {
        Core.gameSaveWorld = "";
        Path dataDirectory = directory.resolve("plugin");

        assertThrows(IllegalStateException.class, () -> Data.loadWorldAsync(plugin));

        await(Data.closeAsync(plugin));
        Databases.closeAll(plugin);

        assertThat(dataDirectory).doesNotExist();
    }

    @Test
    void aliasesAccountToTheExactPlayerRecordInTheCurrentWorld() throws Exception {
        GameAccount account = new GameAccount(12L, "Brov3r", "Brov3r", "123", 1, "user");
        IsoPlayer player = player("Brov3r");

        PersistentData accountData = await(Data.loadAccountAsync(plugin, account));
        accountData.set(VALUE, 7);
        await(accountData.flushAsync());

        assertThat(Data.account(plugin, account)).isSameAs(accountData);
        assertThat(Data.player(plugin, player)).isSameAs(accountData);
        assertThat(await(Data.loadAccountAsync(plugin, account))).isSameAs(accountData);
        assertThat(await(Data.loadPlayerAsync(plugin, player))).isSameAs(accountData);
    }

    private static IsoPlayer player(String username) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(username);
        return player;
    }

    private static Faction faction(String name) {
        Faction faction = mock(Faction.class);
        when(faction.getName()).thenReturn(name);
        return faction;
    }

    private static PluginData pluginData(String id, Path dataDirectory) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(dataDirectory));
        return data;
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
