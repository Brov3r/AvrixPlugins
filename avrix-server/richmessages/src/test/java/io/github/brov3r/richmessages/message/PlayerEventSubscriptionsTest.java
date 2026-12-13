package io.github.brov3r.richmessages.message;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerEventSubscriptionsTest {

    @Test
    void playerListenersUseTheAvrixServerEventNames() throws NoSuchMethodException {
        assertThat(PlayerActivityListener.class.getMethod("onPlayerConnected", IsoPlayer.class)
                .getAnnotation(SubscribeEvent.class))
                .isNotNull()
                .extracting(SubscribeEvent::value)
                .isEqualTo(AvrixEvents.PLAYER_CONNECTED);
        assertThat(PlayerActivityListener.class.getMethod("onPlayerDisconnected", IsoPlayer.class)
                .getAnnotation(SubscribeEvent.class))
                .isNotNull()
                .extracting(SubscribeEvent::value)
                .isEqualTo(AvrixEvents.PLAYER_DISCONNECT);
        assertThat(AdvertisementScheduler.class.getMethod("onPlayerConnected", IsoPlayer.class)
                .getAnnotation(SubscribeEvent.class))
                .isNotNull()
                .extracting(SubscribeEvent::value)
                .isEqualTo(AvrixEvents.PLAYER_CONNECTED);
    }

    @Test
    void deathAttributionUsesTheRealEventWithoutAnEarlierCharacterDeathSubscription()
            throws NoSuchMethodException {
        Method attributed = PlayerActivityListener.class.getDeclaredMethod(
                "onPlayerDeathAttributed", IsoPlayer.class, IsoGameCharacter.class);
        assertThat(attributed.getAnnotation(SubscribeEvent.class))
                .isNotNull()
                .extracting(SubscribeEvent::value)
                .isEqualTo(AvrixEvents.PLAYER_DEATH_ATTRIBUTED);

        Method legacy = PlayerActivityListener.class.getDeclaredMethod("onCharacterDeath", IsoGameCharacter.class);
        assertThat(legacy.getAnnotation(SubscribeEvent.class)).isNull();
        assertThat(Arrays.stream(PlayerActivityListener.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(SubscribeEvent.class))
                .filter(Objects::nonNull)
                .map(SubscribeEvent::value)
                .toList())
                .doesNotContain("OnCharacterDeath");
    }
}
