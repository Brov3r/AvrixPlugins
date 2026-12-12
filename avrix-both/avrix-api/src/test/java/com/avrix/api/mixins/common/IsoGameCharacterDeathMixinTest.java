package com.avrix.api.mixins.common;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.core.random.RandStandard;
import zombie.network.GameClient;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IsoGameCharacterDeathMixinTest {
    private final IsoGameCharacterDeathMixin hook = mock(IsoGameCharacterDeathMixin.class, CALLS_REAL_METHODS);
    private final List<Death> deaths = new ArrayList<>();
    private final Object listener = new Object() {
        @SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
        void onDeath(IsoPlayer victim, IsoGameCharacter killer) {
            deaths.add(new Death(victim, killer));
        }
    };
    private boolean previousClient;

    @BeforeAll
    static void initializeGameRandomizer() {
        RandStandard.INSTANCE.init();
    }

    @BeforeEach
    void startListeningOnTheAuthoritativeSide() {
        previousClient = GameClient.client;
        GameClient.client = false;
        EventManager.register(listener);
    }

    @AfterEach
    void restoreTheClientFlagAndUnregister() {
        GameClient.client = previousClient;
        EventManager.unregister(listener);
    }

    @Test
    void publishesOnlyTheKillThatFirstCommittedTheFlag() {
        IsoPlayer victim = mock(IsoPlayer.class);
        IsoPlayer firstKiller = mock(IsoPlayer.class);
        IsoPlayer laterKiller = mock(IsoPlayer.class);
        AtomicBoolean killDone = new AtomicBoolean();
        AtomicInteger nativeCalls = new AtomicInteger();
        when(victim.isOnKillDone()).thenAnswer(invocation -> killDone.get());
        when(victim.isDead()).thenReturn(true);
        Operation<Void> commit = arguments -> {
            killDone.set((boolean) arguments[1]);
            nativeCalls.incrementAndGet();
            return null;
        };

        hook.avrix$attributeDeath(victim, true, commit, firstKiller, null, false, null);
        hook.avrix$attributeDeath(victim, true, commit, laterKiller, null, false, null);

        assertThat(nativeCalls.get()).isEqualTo(2);
        assertThat(deaths).containsExactly(new Death(victim, firstKiller));
    }

    @Test
    void publishesDeathWithNoAttributedKiller() {
        IsoPlayer victim = mock(IsoPlayer.class);
        when(victim.isOnKillDone()).thenReturn(false, true);
        when(victim.isDead()).thenReturn(true);

        hook.avrix$attributeDeath(victim, true, arguments -> null, null, null, false, null);

        assertThat(deaths).containsExactly(new Death(victim, null));
    }

    @Test
    void ignoresUncommittedKillsAnimalsAndClientReplication() {
        IsoPlayer uncommitted = mock(IsoPlayer.class);
        when(uncommitted.isDead()).thenReturn(true);
        IsoAnimal animal = mock(IsoAnimal.class);
        when(animal.isOnKillDone()).thenReturn(false, true);
        when(animal.isDead()).thenReturn(true);
        IsoPlayer remote = mock(IsoPlayer.class);
        when(remote.isOnKillDone()).thenReturn(false, true);
        when(remote.isDead()).thenReturn(true);
        Operation<Void> original = arguments -> null;

        hook.avrix$attributeDeath(uncommitted, true, original, null, null, false, null);
        hook.avrix$attributeDeath(animal, true, original, null, null, false, null);
        GameClient.client = true;
        hook.avrix$attributeDeath(remote, true, original, null, null, false, null);

        assertThat(deaths).isEmpty();
    }

    private record Death(IsoPlayer victim, IsoGameCharacter killer) {
    }
}
