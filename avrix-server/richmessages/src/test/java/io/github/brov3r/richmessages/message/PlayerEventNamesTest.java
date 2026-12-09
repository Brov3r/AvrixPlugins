package io.github.brov3r.richmessages.message;

import com.avrix.api.events.ServerEvents;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerEventNamesTest {

    @Test
    void constantsMatchTheAvrixServerEventNames() {
        assertThat(PlayerEventNames.PLAYER_CONNECTED)
                .isEqualTo(ServerEvents.PLAYER_CONNECTED.getEventName());
        assertThat(PlayerEventNames.PLAYER_DISCONNECT)
                .isEqualTo(ServerEvents.PLAYER_DISCONNECT.getEventName());
    }
}
