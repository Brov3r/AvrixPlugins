package io.github.brov3r.richmessages.mixins;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MixinStateTest {

    @AfterEach
    void resetState() {
        MixinState.setVanillaMotdDisabled(false);
    }

    @Test
    void togglesVanillaMotdSuppression() {
        assertThat(MixinState.isVanillaMotdDisabled()).isFalse();

        MixinState.setVanillaMotdDisabled(true);
        assertThat(MixinState.isVanillaMotdDisabled()).isTrue();

        MixinState.setVanillaMotdDisabled(false);
        assertThat(MixinState.isVanillaMotdDisabled()).isFalse();
    }
}
