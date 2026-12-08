package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.AdvertisementSettings;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;

class AdvertisementSchedulerTest {

    @Test
    void disabledSchedulerSkipsTicks() {
        AdvertisementScheduler scheduler = new AdvertisementScheduler(
                AdvertisementSettings.disabled(),
                null
        );

        assertThatCode(() -> scheduler.onTick(1L)).doesNotThrowAnyException();
    }

    @Test
    void schedulerWithoutMessagesSkipsTicks() {
        AdvertisementSettings settings = new AdvertisementSettings(
                true,
                10,
                5,
                "random",
                List.of()
        );
        AdvertisementScheduler scheduler = new AdvertisementScheduler(settings, null);

        assertThatCode(() -> scheduler.onTick(1L)).doesNotThrowAnyException();
    }
}
