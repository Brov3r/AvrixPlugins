package io.github.brov3r.richmessages.message;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerPlaceholdersTest {

    @Test
    void formatsSteamIdOrUnknownInNosteamMode() {
        assertThat(PlayerPlaceholders.steamId(76561198000000000L)).isEqualTo("76561198000000000");
        assertThat(PlayerPlaceholders.steamId(0L)).isEqualTo(PlayerPlaceholders.UNKNOWN);
        assertThat(PlayerPlaceholders.steamId(-1L)).isEqualTo(PlayerPlaceholders.UNKNOWN);
    }

    @Test
    void parsesUnsignedSteamIdOrUnknown() {
        assertThat(PlayerPlaceholders.steamId(Optional.of("76561198000000000")))
                .isEqualTo(76561198000000000L);
        assertThat(PlayerPlaceholders.steamId(Optional.of("18446744073709551615")))
                .isEqualTo(-1L);
        assertThat(PlayerPlaceholders.steamId(Optional.empty())).isZero();
        assertThat(PlayerPlaceholders.steamId(Optional.of("not-a-number"))).isZero();
    }

    @Test
    void mapsConnectionPingOrUnknown() {
        assertThat(PlayerPlaceholders.connectionPing(OptionalInt.of(42))).isEqualTo(42);
        assertThat(PlayerPlaceholders.connectionPing(OptionalInt.of(0))).isZero();
        assertThat(PlayerPlaceholders.connectionPing(OptionalInt.empty())).isEqualTo(-1);
    }

    @Test
    void formatsPingOrUnknownWhenUnavailable() {
        assertThat(PlayerPlaceholders.ping(0)).isEqualTo("0");
        assertThat(PlayerPlaceholders.ping(42)).isEqualTo("42");
        assertThat(PlayerPlaceholders.ping(-1)).isEqualTo(PlayerPlaceholders.UNKNOWN);
    }

    @Test
    void formatsRoleOrUnknownWhenMissing() {
        assertThat(PlayerPlaceholders.role("admin")).isEqualTo("admin");
        assertThat(PlayerPlaceholders.role(null)).isEqualTo(PlayerPlaceholders.UNKNOWN);
        assertThat(PlayerPlaceholders.role(" ")).isEqualTo(PlayerPlaceholders.UNKNOWN);
    }

    @Test
    void writesPrefixedPlaceholders() {
        Map<String, String> context = new HashMap<>();

        PlayerPlaceholders.put(context, "ATTACKER", "vip", 42, 76561198000000000L);

        assertThat(context)
                .containsEntry("ATTACKER_ROLE", "vip")
                .containsEntry("ATTACKER_PING", "42")
                .containsEntry("ATTACKER_STEAMID", "76561198000000000");
    }

    @Test
    void writesUnknownPlaceholdersWithoutPrefix() {
        Map<String, String> context = new HashMap<>();

        PlayerPlaceholders.putUnknown(context, "");

        assertThat(context)
                .containsEntry("ROLE", PlayerPlaceholders.UNKNOWN)
                .containsEntry("PING", PlayerPlaceholders.UNKNOWN)
                .containsEntry("STEAMID", PlayerPlaceholders.UNKNOWN);
    }
}
