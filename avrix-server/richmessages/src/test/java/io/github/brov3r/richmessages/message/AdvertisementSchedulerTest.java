package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.AdvertisementSettings;
import io.github.brov3r.richmessages.config.MessageTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class AdvertisementSchedulerTest {
    private static final long SECOND = 1_000_000_000L;

    @Test
    void disabledSchedulerDoesNotBroadcast() {
        Fixture fixture = new Fixture(AdvertisementSettings.disabled());
        fixture.players.set(1);
        fixture.now.set(10 * SECOND);

        fixture.scheduler.onTick(1L);

        assertThat(fixture.broadcasts).hasValue(0);
        assertThat(fixture.playerReads).hasValue(0);
    }

    @Test
    void schedulerWithoutMessagesDoesNotBroadcast() {
        Fixture fixture = new Fixture(new AdvertisementSettings(
                true,
                10,
                5,
                "random",
                List.of()
        ));
        fixture.players.set(1);
        fixture.now.set(10 * SECOND);

        fixture.scheduler.onTick(1L);

        assertThat(fixture.broadcasts).hasValue(0);
    }

    @Test
    void checksTheTimerBeforeReadingThePlayerCount() {
        Fixture fixture = new Fixture(10, 5);

        fixture.now.set(4 * SECOND);
        fixture.scheduler.onTick(1L);

        assertThat(fixture.playerReads).hasValue(0);
        assertThat(fixture.broadcasts).hasValue(0);
    }

    @Test
    void broadcastsWhenTheTimerExpiresAndPlayersAreOnline() {
        Fixture fixture = new Fixture(10, 5);
        fixture.players.set(1);

        fixture.now.set(5 * SECOND);
        fixture.scheduler.onTick(1L);
        fixture.now.set(9 * SECOND);
        fixture.scheduler.onTick(2L);
        fixture.now.set(15 * SECOND);
        fixture.scheduler.onTick(3L);

        assertThat(fixture.broadcasts).hasValue(2);
    }

    @Test
    void emptyServerDoesNotPostponeTheTimer() {
        Fixture fixture = new Fixture(10, 5);
        fixture.players.set(0);

        fixture.now.set(5 * SECOND);
        fixture.scheduler.onTick(1L);
        assertThat(fixture.broadcasts).hasValue(0);

        fixture.now.set(6 * SECOND);
        fixture.players.set(1);
        fixture.scheduler.onTick(2L);

        assertThat(fixture.broadcasts).hasValue(1);
    }

    @Test
    void playerConnectRestartsTheInitialDelay() {
        Fixture fixture = new Fixture(10, 5);
        fixture.players.set(0);

        fixture.now.set(5 * SECOND);
        fixture.scheduler.onTick(1L);
        assertThat(fixture.broadcasts).hasValue(0);

        fixture.now.set(6 * SECOND);
        fixture.players.set(1);
        fixture.scheduler.onPlayerConnected(null);
        fixture.now.set(10 * SECOND);
        fixture.scheduler.onTick(2L);
        assertThat(fixture.broadcasts).hasValue(0);

        fixture.now.set(11 * SECOND);
        fixture.scheduler.onTick(3L);
        assertThat(fixture.broadcasts).hasValue(1);
    }

    @Test
    void serverStartRestartsTheInitialDelay() {
        Fixture fixture = new Fixture(10, 5);
        fixture.players.set(1);
        fixture.now.set(100 * SECOND);

        fixture.scheduler.onServerStarted();
        fixture.now.set(104 * SECOND);
        fixture.scheduler.onTick(1L);
        assertThat(fixture.broadcasts).hasValue(0);

        fixture.now.set(105 * SECOND);
        fixture.scheduler.onTick(2L);
        assertThat(fixture.broadcasts).hasValue(1);
    }

    @Test
    void unavailableChatDoesNotDiscardTheDueTimer() {
        Fixture fixture = new Fixture(10, 5);
        fixture.players.set(1);
        fixture.chatReady.set(false);
        fixture.now.set(5 * SECOND);

        fixture.scheduler.onTick(1L);
        assertThat(fixture.broadcasts).hasValue(0);

        fixture.chatReady.set(true);
        fixture.scheduler.onTick(2L);
        assertThat(fixture.broadcasts).hasValue(1);
    }

    private static final class Fixture {
        private final AtomicLong now = new AtomicLong();
        private final AtomicInteger players = new AtomicInteger();
        private final AtomicInteger playerReads = new AtomicInteger();
        private final AtomicInteger broadcasts = new AtomicInteger();
        private final AtomicBoolean chatReady = new AtomicBoolean(true);
        private final AdvertisementScheduler scheduler;

        private Fixture(int intervalSeconds, int initialDelaySeconds) {
            this(new AdvertisementSettings(
                    true,
                    intervalSeconds,
                    initialDelaySeconds,
                    "random",
                    List.of(new MessageTemplate("advertisement", ""))
            ));
        }

        private Fixture(AdvertisementSettings settings) {
            scheduler = new AdvertisementScheduler(
                    settings,
                    broadcasts::incrementAndGet,
                    now::get,
                    () -> {
                        playerReads.incrementAndGet();
                        return players.get();
                    },
                    chatReady::get
            );
        }
    }
}
