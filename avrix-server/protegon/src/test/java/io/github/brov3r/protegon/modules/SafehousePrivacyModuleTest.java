package io.github.brov3r.protegon.modules;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.Test;
import zombie.core.raknet.UdpConnection;
import zombie.iso.areas.SafeHouse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies metadata snapshot caching, resync short-circuiting, disconnect cleanup, and the
 * event registration wiring.
 */
class SafehousePrivacyModuleTest {

    @Test
    void metadataSnapshotIsBuiltOnceAndReused() {
        SafehousePrivacyModule.MetadataContext context =
                new SafehousePrivacyModule.MetadataContext(null);
        ArrayList<SafeHouse> snapshot = new ArrayList<>();
        AtomicInteger builds = new AtomicInteger();

        ArrayList<SafeHouse> first = context.resolve(() -> {
            builds.incrementAndGet();
            return snapshot;
        });
        ArrayList<SafeHouse> second = context.resolve(() -> {
            builds.incrementAndGet();
            return new ArrayList<>();
        });

        assertThat(first).isSameAs(snapshot);
        assertThat(second).as("subsequent metadata reads reuse the same list")
                .isSameAs(first);
        assertThat(builds).as("the snapshot supplier runs only once")
                .hasValue(1);
    }

    @Test
    void rejectsMissingOrNullConnectionEntries() {
        assertThat(SafehousePrivacyModule.hasFullyConnected(null)).isFalse();
        assertThat(SafehousePrivacyModule.hasFullyConnected(List.of())).isFalse();
        assertThat(SafehousePrivacyModule.hasFullyConnected(
                Collections.singletonList(null))).isFalse();
    }

    @Test
    void clientDisconnectForgetsKnownSetAndIsRegisteredForTheEvent() throws Exception {
        SafehousePrivacyPolicy policy = new SafehousePrivacyPolicy(64.0d, true, true, true);
        Object connection = new Object();
        policy.markKnown(connection, 7);

        SafehousePrivacyModule.forgetConnection(policy, connection);

        assertThat(policy.isKnown(connection, 7)).isFalse();
        SubscribeEvent annotation = SafehousePrivacyModule.class
                .getMethod("onClientDisconnect", UdpConnection.class, String.class)
                .getAnnotation(SubscribeEvent.class);
        assertThat(annotation).as("client disconnect handler annotation").isNotNull();
        assertThat(annotation.value()).isEqualTo("Avrix_ClientDisconnect");
    }

    @Test
    void registrationSkipsPlayerDisconnectAndBindsClientDisconnect() {
        int playerDisconnects = EventManager.getSubscriberCount(AvrixEvents.PLAYER_DISCONNECT);
        int clientDisconnects = EventManager.getSubscriberCount(AvrixEvents.CLIENT_DISCONNECT);

        Object owner = new Object();
        try {
            EventManager.register(owner, new SafehousePrivacyModule());

            assertThat(EventManager.getSubscriberCount(AvrixEvents.PLAYER_DISCONNECT))
                    .as("player disconnect subscribers added by the module")
                    .isEqualTo(playerDisconnects);
            assertThat(EventManager.getSubscriberCount(AvrixEvents.CLIENT_DISCONNECT))
                    .as("client disconnect subscribers added by the module")
                    .isEqualTo(clientDisconnects + 1);
        } finally {
            EventManager.unregisterAll(owner);
        }
    }
}
