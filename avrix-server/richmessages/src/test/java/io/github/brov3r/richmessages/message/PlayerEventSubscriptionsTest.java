package io.github.brov3r.richmessages.message;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;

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
}
