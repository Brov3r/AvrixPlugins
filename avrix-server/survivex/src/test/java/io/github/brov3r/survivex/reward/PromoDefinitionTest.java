package io.github.brov3r.survivex.reward;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromoDefinitionTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void defaultsAndTrimmedCodeSpelling() {
        PromoDefinition definition = PromoDefinition.parse(
                new String[]{" TV-2026 ", "kit", "starter"}, NOW);

        assertEquals("TV-2026", definition.code());
        assertEquals("kit", definition.type());
        assertEquals("starter", definition.value());
        assertEquals(0, definition.maxUses());
        assertEquals(1, definition.perAccount());
        assertNull(definition.expires());
        assertEquals(0, definition.grantSeconds());
    }

    @Test
    void permissionOptionsMayAppearInAnyOrder() {
        PromoDefinition definition = PromoDefinition.parse(new String[]{
                "vip", "permission", "survivex.kit.*",
                "duration=1D", "per-account=2", "expires=2h", "uses=5"}, NOW);

        assertEquals("permission", definition.type());
        assertEquals("survivex.kit.*", definition.value());
        assertEquals(5, definition.maxUses());
        assertEquals(2, definition.perAccount());
        assertEquals(NOW.plusSeconds(7200), definition.expires());
        assertEquals(86400, definition.grantSeconds());
    }

    @Test
    void permissionWithoutDurationIsPermanent() {
        PromoDefinition definition = PromoDefinition.parse(
                new String[]{"perm", "permission", "*"}, NOW);

        assertEquals("*", definition.value());
        assertEquals(0, definition.grantSeconds());
        assertNull(definition.expires());
    }

    @Test
    void useLimitsAcceptTheirBoundaries() {
        PromoDefinition unlimited = PromoDefinition.parse(
                new String[]{"free", "kit", "starter", "uses=0"}, NOW);
        PromoDefinition maximum = PromoDefinition.parse(
                new String[]{"max", "kit", "starter",
                        "uses=" + Integer.MAX_VALUE, "per-account=" + Integer.MAX_VALUE}, NOW);

        assertEquals(0, unlimited.maxUses());
        assertEquals(Integer.MAX_VALUE, maximum.maxUses());
        assertEquals(Integer.MAX_VALUE, maximum.perAccount());
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad", "kit", "starter", "uses=2147483648"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad", "kit", "starter", "uses=-1"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad", "kit", "starter", "per-account=0"}, NOW));
    }

    @Test
    void durationsRejectOverflowPastIntegerMaxSeconds() {
        PromoDefinition maximum = PromoDefinition.parse(
                new String[]{"max", "permission", "survivex.vip", "duration=2147483647s"}, NOW);
        PromoDefinition boundary = PromoDefinition.parse(
                new String[]{"days", "permission", "survivex.vip", "duration=24855d"}, NOW);

        assertEquals(Integer.MAX_VALUE, maximum.grantSeconds());
        assertEquals(2147472000, boundary.grantSeconds());
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad", "permission", "survivex.vip", "duration=2147483648s"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad", "permission", "survivex.vip", "duration=24856d"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad", "permission", "survivex.vip", "expires=99999999999999999999w"},
                NOW));
    }

    @Test
    void malformedOptionsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "uses"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "=1"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "uses="}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "unknown=1"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "uses=1", "uses=2"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "uses=1=2"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "uses=many"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "expires=10"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "expires=0s"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "expires=1d12h"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "starter", "duration=1d"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "event", "Some_Event", "duration=1h"}, NOW));
    }

    @Test
    void invalidCodeTypeAndValueAreRejected() {
        assertEquals("A".repeat(64), PromoDefinition.parse(
                new String[]{"A".repeat(64), "kit", "starter"}, NOW).code());
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"A".repeat(65), "kit", "starter"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"bad code", "kit", "starter"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"HELP", "kit", "starter"}, NOW));

        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "KIT", "starter"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "role", "starter"}, NOW));

        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "  "}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "two words"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "kit", "a".repeat(129)}, NOW));
        assertEquals("a".repeat(128), PromoDefinition.parse(
                new String[]{"a", "kit", "a".repeat(128)}, NOW).value());

        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "permission", "-survivex.kit"}, NOW));
        assertThrows(IllegalArgumentException.class, () -> PromoDefinition.parse(
                new String[]{"a", "permission", ".survivex.kit"}, NOW));
    }

    @Test
    void tooFewArgumentsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PromoDefinition.parse(new String[]{"a", "kit"}, NOW));
        assertThrows(IllegalArgumentException.class,
                () -> PromoDefinition.parse(null, NOW));
    }

    @Test
    void eventDefinitionBecomesAnEventOnlyCode() {
        PromoCode code = PromoDefinition.parse(
                new String[]{"event25", "event", "SurviveX_Event", "uses=2"}, NOW).toPromoCode();

        assertTrue(code.eventOnly());
        assertNull(code.reward());
        assertEquals("SurviveX_Event", code.event());
        assertEquals(2, code.maxUses());
        assertEquals(1, code.maxUsesPerAccount());
        assertNull(code.availableUntil());
    }

    @Test
    void kitDefinitionBecomesAValidatedRewardCode() {
        PromoCode code = PromoDefinition.parse(new String[]{
                " Starter ", "kit", "starter-kit",
                "uses=4", "per-account=2", "expires=1h"}, NOW).toPromoCode();

        assertEquals("starter", code.id());
        assertEquals("Starter", code.configuredId());
        assertFalse(code.eventOnly());
        assertNotNull(code.reward());
        assertEquals(4, code.maxUses());
        assertEquals(2, code.maxUsesPerAccount());
        assertEquals(NOW.plusSeconds(3600), code.availableUntil());
    }

    @Test
    void permissionDefinitionBecomesAValidatedRewardCode() {
        PromoCode code = PromoDefinition.parse(new String[]{
                "VIP", "permission", "survivex.kit.*", "duration=30m", "per-account=3"}, NOW)
                .toPromoCode();

        assertEquals("vip", code.id());
        assertFalse(code.eventOnly());
        assertNotNull(code.reward());
        assertEquals(PromoCode.DEFAULT_EVENT, code.event());
        assertEquals(3, code.maxUsesPerAccount());
    }
}
