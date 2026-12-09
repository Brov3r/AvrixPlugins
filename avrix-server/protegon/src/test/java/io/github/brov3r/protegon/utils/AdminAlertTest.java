package io.github.brov3r.protegon.utils;

import io.github.brov3r.protegon.enums.PunishType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the format and anti-flood behaviour of the admin-chat alert helper.
 */
class AdminAlertTest {

    @Test
    void formatIncludesPlayerConnectionAndDetectionDetails() {
        String line = AdminAlert.format(
                "2026-12-09 23:12:45",
                "packetRateGuard",
                "Nick",
                "1.2.3.4",
                "76561198000000000",
                "12.3,45.6,0.0",
                42,
                "812 pkt/s vs 400 pkt/s",
                "kicked"
        );

        assertThat(line).isEqualTo(
                "[Protegon] 2026-12-09 23:12:45 | packetRateGuard | Nick | IP 1.2.3.4"
                        + " | SteamID 76561198000000000 | pos 12.3,45.6,0.0 | ping 42"
                        + " | suspicion: 812 pkt/s vs 400 pkt/s | action: kicked");
    }

    @Test
    void formatWithoutPlayerSlotKeepsConnectionIdentity() {
        String line = AdminAlert.format(
                "2026-12-09 23:12:45",
                "ticketGuard",
                "Nick",
                "1.2.3.4",
                "76561198000000000",
                null,
                17,
                "ticket author mismatch",
                "banned"
        );

        assertThat(line).isEqualTo(
                "[Protegon] 2026-12-09 23:12:45 | ticketGuard | Nick | IP 1.2.3.4"
                        + " | SteamID 76561198000000000 | ping 17"
                        + " | suspicion: ticket author mismatch | action: banned");
    }

    @Test
    void formatWithoutConnectionOrPlayerUsesUnknownFields() {
        String line = AdminAlert.format(
                "2026-12-09 23:12:45",
                "ticketGuard",
                null,
                null,
                null,
                null,
                null,
                "suspicious packet",
                "none"
        );

        assertThat(line).isEqualTo(
                "[Protegon] 2026-12-09 23:12:45 | ticketGuard | unknown | IP unknown"
                        + " | SteamID unknown | suspicion: suspicious packet | action: none");
    }

    @Test
    void negativePingIsOmitted() {
        String line = AdminAlert.format(
                "2026-12-09 23:12:45", "module", "Nick", "1.2.3.4", "unknown",
                null, -1, "suspicion", "none");

        assertThat(line).doesNotContain("ping");
    }

    @Test
    void steamIdZeroIsUnknownAndOtherIdsAreUnsigned() {
        assertThat(AdminAlert.steamId(0L)).isEqualTo("unknown");
        assertThat(AdminAlert.steamId(76561198000000000L)).isEqualTo("76561198000000000");
        assertThat(AdminAlert.steamId(-1L))
                .as("unsigned representation of the maximum 64-bit value")
                .isEqualTo("18446744073709551615");
    }

    @Test
    void playerControlledTextCannotInjectMarkupOrLineBreaks() {
        String escaped = AdminAlert.escape("<script>\r\n\u0001x>");

        assertThat(escaped)
                .isEqualTo("\uFF1Cscript\uFF1E   x\uFF1E")
                .doesNotContain("<", ">", "\r", "\n", "\u0001");
    }

    @Test
    void actionNameMapsEveryPunishmentMode() {
        assertThat(AdminAlert.actionName(PunishType.NOTHING)).isEqualTo("none");
        assertThat(AdminAlert.actionName(PunishType.LOGGING)).isEqualTo("logged");
        assertThat(AdminAlert.actionName(PunishType.KICK)).isEqualTo("kicked");
        assertThat(AdminAlert.actionName(PunishType.BAN)).isEqualTo("banned");
        assertThat(AdminAlert.actionName(null)).isEqualTo("none");
    }

    @Test
    void lineIsTruncatedToTheChatSafeLimit() {
        String line = AdminAlert.format(
                "2026-12-09 23:12:45",
                "module",
                "Nick",
                "1.2.3.4",
                "unknown",
                null,
                null,
                "x".repeat(1_000),
                "none"
        );

        assertThat(line).hasSize(500);
    }

    @Test
    void throttleFirstAlertPassesAndSuppressedCountIsReportedAfterTheWindow() {
        AdminAlert.Throttle throttle = new AdminAlert.Throttle(10_000L, 60_000L);

        assertThat(throttle.decide("module\u0000Nick\u0000suspicion", 0L))
                .isEqualTo(new AdminAlert.Throttle.Decision(true, 0));
        assertThat(throttle.decide("module\u0000Nick\u0000suspicion", 5_000L).deliver())
                .as("repeat inside the window")
                .isFalse();
        assertThat(throttle.decide("module\u0000Nick\u0000suspicion", 9_000L).deliver())
                .as("another repeat inside the window")
                .isFalse();

        AdminAlert.Throttle.Decision resumed = throttle.decide(
                "module\u0000Nick\u0000suspicion", 10_000L);
        assertThat(resumed.deliver()).isTrue();
        assertThat(resumed.suppressed()).isEqualTo(2);

        assertThat(AdminAlert.appendSuppressed("base line", resumed.suppressed()))
                .isEqualTo("base line (+2 suppressed)");
    }

    @Test
    void throttleKeysAreIndependent() {
        AdminAlert.Throttle throttle = new AdminAlert.Throttle(10_000L, 60_000L);

        assertThat(throttle.decide("first", 0L).deliver()).isTrue();
        assertThat(throttle.decide("second", 0L).deliver())
                .as("a distinct module, username, or suspicion is not throttled")
                .isTrue();
        assertThat(throttle.decide("first", 1_000L).deliver()).isFalse();
    }

    @Test
    void throttleKeyIgnoresVariableCounters() {
        String first = AdminAlert.throttleKey("packetRateGuard", "Nick", "812 pkt/s > 400 pkt/s");
        String second = AdminAlert.throttleKey("packetRateGuard", "Nick", "950 pkt/s > 400 pkt/s");

        assertThat(first).isEqualTo(second);
    }

    @Test
    void suppressedSuffixIsNotAddedForTheFirstDelivery() {
        assertThat(AdminAlert.appendSuppressed("base line", 0L)).isEqualTo("base line");
    }
}
