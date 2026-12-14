package io.github.brov3r.protegon.modules;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies packet exemptions and fail-open entry points of the packet rate guard.
 */
class PacketRateGuardModuleTest {

    @Test
    void loginLoadingAndServicePacketsAreExempt() {
        String[] exempt = {
                "Login",
                "LoginQueueRequest",
                "LoginQueueDone",
                "ConnectCoop",
                "Checksum",
                "GoogleAuth",
                "GoogleAuthKey",
                "GoogleAuthRequest",
                "PlayerConnect",
                "CreatePlayer",
                "RequestData",
                "PlayerDataRequest",
                "PlayerUpdateReliable",
                "PlayerUpdateUnreliable",
                "LoadPlayerProfile",
                "ConnectedPlayer",
                "ConnectedCoop",
                "Ping",
                "TimeSync"
        };

        for (String packetType : exempt) {
            assertThat(PacketRateGuardModule.isExemptPacketType(packetType))
                    .as("exempt packet type %s", packetType)
                    .isTrue();
        }
    }

    @Test
    void gameplayPacketsAreNotExempt() {
        assertThat(PacketRateGuardModule.isExemptPacketType("ChatMessageFromPlayer")).isFalse();
        assertThat(PacketRateGuardModule.isExemptPacketType("ClientCommand")).isFalse();
        assertThat(PacketRateGuardModule.isExemptPacketType("ItemTransaction")).isFalse();
        assertThat(PacketRateGuardModule.isExemptPacketType(null)).isFalse();
    }

    @Test
    void nullConnectionAndTypeFailOpen() {
        assertThat(PacketRateGuardModule.shouldCancel(null, null))
                .as("no connection or packet type")
                .isFalse();
        assertThat(PacketRateGuardModule.shouldCancel(null, null, 0L))
                .as("arrival-time overload also fails open")
                .isFalse();
    }

    @Test
    void legacyOverrideKeysAreMappedToCurrentPacketNames() {
        Map<String, Integer> resolved = PacketRateGuardModule.resolveOverrides(Map.of(
                "InvMngReqItem", 7,
                "InvMngRemoveItem", 8,
                "InvMngUpdateItem", 9
        ));

        assertThat(resolved)
                .containsEntry("InventoryRequestItem", 7)
                .containsEntry("InventoryRemoveItem", 8)
                .containsEntry("InventoryUpdateItem", 9)
                .doesNotContainKeys("InvMngReqItem", "InvMngRemoveItem", "InvMngUpdateItem");
    }

    @Test
    void explicitCurrentOverrideKeyWinsOverLegacyAlias() {
        Map<String, Integer> resolved = PacketRateGuardModule.resolveOverrides(Map.of(
                "InvMngReqItem", 7,
                "InventoryRequestItem", 12,
                "InvMngUpdateItem", 9
        ));

        assertThat(resolved)
                .containsEntry("InventoryRequestItem", 12)
                .containsEntry("InventoryUpdateItem", 9);
    }

    @Test
    void explicitNonPositiveCurrentKeySuppressesLegacyAlias() {
        Map<String, Integer> resolved = PacketRateGuardModule.resolveOverrides(Map.of(
                "InvMngReqItem", 7,
                "InventoryRequestItem", 0
        ));

        assertThat(resolved)
                .as("the legacy alias is not used when the current key is present")
                .doesNotContainKey("InventoryRequestItem");
    }

    @Test
    void arrivalTimeFloorNeverMovesBackwards() {
        assertThat(PacketRateGuardModule.monotonicArrivalTime(2_000L, 1_500L))
                .as("out-of-order packet arrival is clamped to the previous timestamp")
                .isEqualTo(2_000L);
        assertThat(PacketRateGuardModule.monotonicArrivalTime(2_000L, 2_500L))
                .as("newer arrival time is kept")
                .isEqualTo(2_500L);
    }

    @Test
    void exemptionDecisionIsCachedUntilTheShortTtlExpires() {
        PacketRateGuardModule.ExemptionCache<String> cache =
                new PacketRateGuardModule.ExemptionCache<>();
        AtomicInteger evaluations = new AtomicInteger();

        assertThat(cache.get("connection", 0L, 1_000L, () -> {
            evaluations.incrementAndGet();
            return true;
        })).isTrue();
        assertThat(cache.get("connection", 500L, 1_000L, () -> {
            evaluations.incrementAndGet();
            return false;
        })).as("cached decision wins inside the TTL").isTrue();
        assertThat(evaluations).hasValue(1);

        assertThat(cache.get("connection", 1_000L, 1_000L, () -> {
            evaluations.incrementAndGet();
            return false;
        })).as("expired decision is recomputed").isFalse();
        assertThat(evaluations).hasValue(2);

        cache.clear();
        assertThat(cache.size()).isZero();
    }

    @Test
    void exemptionCacheIsPerConnection() {
        PacketRateGuardModule.ExemptionCache<String> cache =
                new PacketRateGuardModule.ExemptionCache<>();

        assertThat(cache.get("first", 0L, 1_000L, () -> true)).isTrue();
        assertThat(cache.get("second", 0L, 1_000L, () -> false)).isFalse();
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void rateSuspicionIncludesThePacketTypeAndConfiguredLimit() {
        assertThat(PacketRateGuardModule.rateSuspicion("DirectoryRequest", "400 pkt/s"))
                .isEqualTo("packet rate on DirectoryRequest exceeded 400 pkt/s");
    }
}
