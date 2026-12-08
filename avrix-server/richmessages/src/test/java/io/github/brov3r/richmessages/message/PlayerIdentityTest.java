package io.github.brov3r.richmessages.message;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerIdentityTest {

    @Test
    void nullPlayerHasNoIdentity() {
        assertThat(PlayerIdentity.of(null)).isNull();
    }

    @Test
    void normalizesMissingIdentityFields() {
        PlayerIdentity identity = new PlayerIdentity(null, 0L, null);

        assertThat(identity.username()).isEmpty();
        assertThat(identity.steamId()).isZero();
        assertThat(identity.roleName()).isEmpty();
    }
}
