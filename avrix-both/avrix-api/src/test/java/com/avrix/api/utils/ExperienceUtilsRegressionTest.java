package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import zombie.Lua.LuaEventManager;
import zombie.Lua.LuaManager;
import zombie.SandboxOptions;
import zombie.ZomboidFileSystem;
import zombie.ZomboidFileSystem.PZFolder;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoGameCharacter.XP;
import zombie.characters.IsoPlayer;
import zombie.characters.NetworkPlayerAI;
import zombie.characters.SurvivorDesc;
import zombie.characters.skills.PerkFactory;
import zombie.characters.skills.PerkFactory.Perk;
import zombie.characters.traits.CharacterTraits;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.core.random.Rand;
import zombie.core.random.RandStandard;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerOptions;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExperienceUtilsRegressionTest {
    private static final short ONLINE_ID = 101;
    private static final long GUID = 1001L;
    private static final Perk PERK = PerkFactory.Perks.Woodwork;

    private final int[] previousCosts = new int[10];
    private IsoPlayer player;
    private XP experience;
    private NetworkPlayerAI ai;
    private boolean registered;
    private boolean previousServer;
    private boolean previousClient;
    private UdpEngine previousEngine;
    private IsoPlayer previousOnlinePlayer;
    private boolean previousGlobalToggle;
    private double previousGlobalMultiplier;

    @BeforeAll
    static void initializeGameOptions(@TempDir Path mediaRoot) throws ReflectiveOperationException {
        // ServerOptions draws ResetID before the normal game startup initializes the generator.
        try (MockedStatic<Rand> ignored = mockStatic(Rand.class, invocation -> {
            Object[] arguments = invocation.getArguments();
            if (invocation.getMethod().getName().equals("Next")
                    && arguments.length == 1 && arguments[0] instanceof Integer bound && bound == 1_000_000_000) {
                return 1;
            }
            return invocation.callRealMethod();
        })) {
            ServerOptions.getInstance();
        }
        RandStandard.INSTANCE.init();

        Field workdir = ZomboidFileSystem.class.getDeclaredField("workdir");
        workdir.setAccessible(true);
        PZFolder mediaFolder = (PZFolder) workdir.get(ZomboidFileSystem.instance);
        File previousMediaRoot = mediaFolder.canonicalFile;
        // Keep the native sandbox options without loading the game's Lua scripts or presets.
        try (MockedStatic<LuaManager> ignored = mockStatic(LuaManager.class)) {
            mediaFolder.canonicalFile = mediaRoot.toFile();
            SandboxOptions.getInstance();
        } finally {
            mediaFolder.canonicalFile = previousMediaRoot;
        }
    }

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousEngine = GameServer.udpEngine;
        previousOnlinePlayer = GameServer.IDToPlayerMap.get(ONLINE_ID);
        GameServer.server = false;
        GameClient.client = false;
        GameServer.udpEngine = null;
        var multipliers = SandboxOptions.instance.multipliersConfig;
        previousGlobalToggle = multipliers.xpMultiplierGlobalToggle.getValue();
        previousGlobalMultiplier = multipliers.xpMultiplierGlobal.getValue();
        multipliers.xpMultiplierGlobalToggle.setValue(true);
        multipliers.xpMultiplierGlobal.setValue(2.0);

        for (int level = 1; level <= previousCosts.length; level++) {
            previousCosts[level - 1] = (int) PERK.getXpForLevel(level);
        }
        setCosts(new int[]{100, 200, 300, 400, 500, 600, 700, 800, 900, 1000});
        registered = PerkFactory.PerkList.contains(PERK);
        if (!registered) {
            PerkFactory.PerkList.add(PERK);
        }

        player = mock(IsoPlayer.class);
        ai = mock(NetworkPlayerAI.class);
        experience = player.new XP(player);
        Field traits = IsoGameCharacter.class.getDeclaredField("characterTraits");
        traits.setAccessible(true);
        traits.set(player, mock(CharacterTraits.class));
        SurvivorDesc descriptor = mock(SurvivorDesc.class);
        HashMap<Perk, Integer> boosts = new HashMap<>();
        boosts.put(PERK, 1);
        when(descriptor.getXPBoostMap()).thenReturn(boosts);
        when(player.getDescriptor()).thenReturn(descriptor);
        when(player.getXp()).thenReturn(experience);
        when(player.getNetworkCharacterAI()).thenReturn(ai);
        when(player.isLocalPlayer()).thenReturn(true);
        AtomicInteger level = new AtomicInteger();
        when(player.getPerkLevel(PERK)).thenAnswer(ignored -> level.get());
        doAnswer(invocation -> {
            level.set(invocation.getArgument(1));
            return null;
        }).when(player).setPerkLevelDebug(eq(PERK), anyInt());
        doAnswer(ignored -> {
            level.incrementAndGet();
            return null;
        }).when(player).LevelPerk(PERK);
    }

    @AfterEach
    void tearDown() {
        setCosts(previousCosts);
        if (!registered) {
            PerkFactory.PerkList.remove(PERK);
        }
        SandboxOptions.instance.multipliersConfig.xpMultiplierGlobalToggle.setValue(previousGlobalToggle);
        SandboxOptions.instance.multipliersConfig.xpMultiplierGlobal.setValue(previousGlobalMultiplier);
        GameServer.PlayerToAddressMap.remove(player);
        if (previousOnlinePlayer == null) {
            GameServer.IDToPlayerMap.remove(ONLINE_ID);
        } else {
            GameServer.IDToPlayerMap.put(ONLINE_ID, previousOnlinePlayer);
        }
        GameServer.udpEngine = previousEngine;
        GameServer.server = previousServer;
        GameClient.client = previousClient;
    }

    @Test
    void gameplayXpUsesVanillaMultipliersButAbsoluteXpAndLevelAreExact() {
        experience.addXpMultiplier(PERK, 2.0f, 1, 4);
        try (MockedStatic<LuaEventManager> ignored = mockStatic(LuaEventManager.class)) {
            assertThat(ExperienceUtils.addXp(player, PERK, 12.0f)).isTrue();
            assertThat(ExperienceUtils.getXp(player, PERK)).isEqualTo(48.0f);
            assertThat(ExperienceUtils.removeXp(player, PERK, 2.0f)).isTrue();
            assertThat(ExperienceUtils.getXp(player, PERK)).isEqualTo(40.0f);
        }

        assertThat(ExperienceUtils.setXp(player, PERK, 150.25f)).isTrue();
        assertThat(ExperienceUtils.getXp(player, PERK)).isEqualTo(150.25f);
        assertThat(ExperienceUtils.getLevel(player, PERK)).isEqualTo(1);
        assertThat(ExperienceUtils.setLevel(player, PERK, 1)).isFalse();
        assertThat(ExperienceUtils.getXp(player, PERK)).isEqualTo(150.25f);
        assertThat(ExperienceUtils.setLevel(player, PERK, 2)).isTrue();
        assertThat(ExperienceUtils.getXp(player, PERK)).isEqualTo(300.0f);
        assertThat(ExperienceUtils.getLevel(player, PERK)).isEqualTo(2);
        assertThat(ExperienceUtils.setXp(player, PERK, 99.0f)).isTrue();
        assertThat(ExperienceUtils.getLevel(player, PERK)).isZero();
    }

    @Test
    void rejectsImpossibleAndUnchangedProgressWithoutMutatingTheStoredXp() {
        when(player.isAsleep()).thenReturn(true);
        assertThat(ExperienceUtils.addXp(player, PERK, 10.0f)).isFalse();
        float cap = PERK.getTotalXpForLevel(10);
        assertThat(ExperienceUtils.setXp(player, PERK, cap - 1.0f)).isTrue();
        when(player.isAsleep()).thenReturn(false);

        try (MockedStatic<LuaEventManager> ignored = mockStatic(LuaEventManager.class)) {
            assertThat(ExperienceUtils.addXp(player, PERK, 100.0f)).isTrue();
        }
        assertThat(ExperienceUtils.addXp(player, PERK, 1.0f)).isFalse();
        assertThat(ExperienceUtils.setXp(player, PERK, cap)).isFalse();
        assertThat(ExperienceUtils.setXp(player, PERK, cap + 1.0f)).isFalse();
        assertThat(ExperienceUtils.setXp(player, PERK, Float.NaN)).isFalse();
        assertThat(ExperienceUtils.removeXp(player, PERK, Float.POSITIVE_INFINITY)).isFalse();
        assertThat(ExperienceUtils.addXp(player, PERK, -Float.MAX_VALUE)).isFalse();
        assertThat(ExperienceUtils.setLevel(player, PERK, 11)).isFalse();
        assertThat(ExperienceUtils.getXp(player, PERK)).isEqualTo(cap);
        assertThat(ExperienceUtils.getLevel(player, PERK)).isEqualTo(10);
    }

    @Test
    void gameplayXpReturnsFalseWhenTheSandboxMultiplierPreventsAnyChange() {
        SandboxOptions.instance.multipliersConfig.xpMultiplierGlobal.setValue(0.0);
        assertThat(ExperienceUtils.setXp(player, PERK, 50.0f)).isTrue();

        try (MockedStatic<LuaEventManager> ignored = mockStatic(LuaEventManager.class)) {
            assertThat(ExperienceUtils.addXp(player, PERK, 10.0f)).isFalse();
        }
        assertThat(experience.getXP(PERK)).isEqualTo(50.0f);
    }

    @Test
    void serverRequiresAReadyOwnerAndUsesTheVanillaXpSyncAfterChangingProgress() {
        GameServer.server = true;
        when(player.getOnlineID()).thenReturn(ONLINE_ID);
        GameServer.IDToPlayerMap.put(ONLINE_ID, player);
        GameServer.PlayerToAddressMap.put(player, GUID);
        UdpEngine engine = mock(UdpEngine.class);
        GameServer.udpEngine = engine;
        UdpConnection owner = mock(UdpConnection.class);
        when(engine.getActiveConnection(GUID)).thenReturn(owner);
        when(owner.hasPlayer(player)).thenReturn(true);

        assertThat(ExperienceUtils.setXp(player, PERK, 10.0f)).isFalse();
        assertThat(experience.getXP(PERK)).isZero();
        verify(ai, never()).syncXp();

        when(owner.isFullyConnected()).thenReturn(true);
        assertThat(ExperienceUtils.setXp(player, PERK, 10.0f)).isTrue();
        assertThat(experience.getXP(PERK)).isEqualTo(10.0f);
        verify(ai).updateXpChecker();
        verify(ai).syncXp();
    }

    @Test
    void multiplayerClientCannotChangeProgressLocally() {
        GameClient.client = true;

        assertThat(ExperienceUtils.setXp(player, PERK, 17.0f)).isFalse();
        assertThat(ExperienceUtils.setLevel(player, PERK, 4)).isFalse();
        assertThat(experience.getXP(PERK)).isZero();
    }

    private static void setCosts(int[] costs) {
        PERK.xp1 = costs[0];
        PERK.xp2 = costs[1];
        PERK.xp3 = costs[2];
        PERK.xp4 = costs[3];
        PERK.xp5 = costs[4];
        PERK.xp6 = costs[5];
        PERK.xp7 = costs[6];
        PERK.xp8 = costs[7];
        PERK.xp9 = costs[8];
        PERK.xp10 = costs[9];
    }
}
