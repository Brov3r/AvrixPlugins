package io.github.brov3r.survivex.reward;

import io.github.brov3r.survivex.kit.RewardEvents;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromoCodeTest {

    @Test
    void defaultsApplyWhenOptionalFieldsAreAbsent() {
        PromoCode code = PromoCode.parse(" WELCOME ", CommentedConfigurationNode.root());

        assertEquals("welcome", code.id());
        assertEquals("WELCOME", code.configuredId());
        assertNull(code.reward());
        assertTrue(code.eventOnly());
        assertEquals(PromoCode.DEFAULT_EVENT, code.event());
        assertEquals(0, code.maxUses());
        assertEquals(1, code.maxUsesPerAccount());
        assertNull(code.availableFrom());
        assertNull(code.availableUntil());
    }

    @Test
    void canonicalIdTrimsAndFoldsCase() {
        assertEquals("vip-2026", PromoCode.canonicalId("  VIP-2026 "));
        assertEquals("vip-2026", PromoCode.parse("ViP-2026", CommentedConfigurationNode.root()).id());
    }

    @Test
    void kitRewardIsParsedThroughTheSharedRewardParser() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("reward", "kit").raw("starter");

        PromoCode code = PromoCode.parse("KIT", node);

        assertFalse(code.eventOnly());
        assertNotNull(code.reward());
    }

    @Test
    void invalidLimitsAreRejected() {
        CommentedConfigurationNode negativeUses = CommentedConfigurationNode.root();
        negativeUses.node("max-uses").raw(-1);
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("negative", negativeUses));

        CommentedConfigurationNode zeroPerAccount = CommentedConfigurationNode.root();
        zeroPerAccount.node("max-uses-per-account").raw(0);
        assertThrows(IllegalArgumentException.class,
                () -> PromoCode.parse("zero-per-account", zeroPerAccount));

        CommentedConfigurationNode negativePerAccount = CommentedConfigurationNode.root();
        negativePerAccount.node("max-uses-per-account").raw(-2);
        assertThrows(IllegalArgumentException.class,
                () -> PromoCode.parse("negative-per-account", negativePerAccount));

        CommentedConfigurationNode fractional = CommentedConfigurationNode.root();
        fractional.node("max-uses-per-account").raw(1.5);
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("fractional", fractional));

        CommentedConfigurationNode text = CommentedConfigurationNode.root();
        text.node("max-uses").raw("many");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("text", text));
    }

    @Test
    void invalidEventIsRejected() {
        CommentedConfigurationNode blank = CommentedConfigurationNode.root();
        blank.node("event").raw("   ");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("blank", blank));

        CommentedConfigurationNode spaced = CommentedConfigurationNode.root();
        spaced.node("event").raw("Two Words");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("spaced", spaced));

        CommentedConfigurationNode numeric = CommentedConfigurationNode.root();
        numeric.node("event").raw(42);
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("numeric", numeric));
    }

    @Test
    void invalidTimeWindowsAreRejected() {
        CommentedConfigurationNode reversed = CommentedConfigurationNode.root();
        reversed.node("available-from").raw("2026-01-02T00:00:00Z");
        reversed.node("available-until").raw("2026-01-01T00:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("reversed", reversed));

        CommentedConfigurationNode empty = CommentedConfigurationNode.root();
        empty.node("available-from").raw("2026-01-01T00:00:00Z");
        empty.node("available-until").raw("2026-01-01T00:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("empty", empty));

        CommentedConfigurationNode malformed = CommentedConfigurationNode.root();
        malformed.node("available-from").raw("tomorrow");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("malformed", malformed));

        CommentedConfigurationNode numeric = CommentedConfigurationNode.root();
        numeric.node("available-until").raw(123);
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("numeric", numeric));
    }

    @Test
    void availabilityWindowIncludesStartAndExcludesEnd() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("available-from").raw("2026-01-01T00:00:00Z");
        node.node("available-until").raw("2026-01-02T00:00:00Z");
        PromoCode code = PromoCode.parse("event", node);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Instant end = Instant.parse("2026-01-02T00:00:00Z");

        assertTrue(code.availableAt(start));
        assertTrue(code.availableAt(end.minusNanos(1)));
        assertFalse(code.availableAt(start.minusNanos(1)));
        assertFalse(code.availableAt(end));
    }

    @Test
    void blankIdWhitespaceAndNonMappingNodesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PromoCode.parse("   ", CommentedConfigurationNode.root()));
        assertThrows(IllegalArgumentException.class,
                () -> PromoCode.parse("two words", CommentedConfigurationNode.root()));

        CommentedConfigurationNode scalar = CommentedConfigurationNode.root();
        scalar.raw("not a map");
        assertThrows(IllegalArgumentException.class, () -> PromoCode.parse("scalar", scalar));
    }

    @Test
    void loaderCanonicalizesCodesAndSkipsInvalidEntries() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("promo-codes", "MiXeD", "max-uses").raw(3);
        root.node("promo-codes", "broken").raw("not a map");
        root.node("promo-codes", "bad-limit", "max-uses-per-account").raw(0);

        Map<String, PromoCode> codes = PromoCodes.load(root);

        assertEquals(1, codes.size());
        assertNotNull(codes.get("mixed"));
        assertEquals(3, codes.get("mixed").maxUses());
        assertFalse(codes.containsKey("broken"));
        assertFalse(codes.containsKey("bad-limit"));
    }

    @Test
    void reservedRewardEventsCannotBeUsedAsPromoEvents() {
        for (String event : reservedRewardEvents()) {
            CommentedConfigurationNode yaml = CommentedConfigurationNode.root();
            yaml.node("promo-codes", "yaml-code", "event").raw(event);
            assertTrue(PromoCodes.load(yaml).isEmpty(), event);

            assertThrows(IllegalArgumentException.class,
                    () -> PromoDefinition.parse(new String[]{"cmd-code", "event", event},
                            Instant.EPOCH),
                    event);
        }

        CommentedConfigurationNode promo = CommentedConfigurationNode.root();
        promo.node("event").raw(RewardEvents.PROMO_REDEEMED);
        assertEquals(RewardEvents.PROMO_REDEEMED, PromoCode.parse("promo", promo).event());
        assertEquals(RewardEvents.PROMO_REDEEMED, PromoCode.DEFAULT_EVENT);
    }

    private static List<String> reservedRewardEvents() {
        return List.of(RewardEvents.KIT_CLAIMED, RewardEvents.DAILY_CLAIMED,
                RewardEvents.REFERRAL_BOUND, RewardEvents.REFERRAL_INVITER_CLAIMED,
                RewardEvents.REFERRAL_INVITEE_CLAIMED);
    }
}
