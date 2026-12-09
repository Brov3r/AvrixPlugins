package io.github.brov3r.protegon.handlers;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the ignored-packet-type cache used by packet logging.
 */
class OnAddIncomingHandlerTest {

    @Test
    void ignoredTypesAreResolvedOncePerConfigurationNode() {
        OnAddIncomingHandler.PacketTypeCache cache = new OnAddIncomingHandler.PacketTypeCache();
        CommentedConfigurationNode firstRoot = CommentedConfigurationNode.root();
        AtomicInteger resolutions = new AtomicInteger();

        Set<String> first = cache.get(firstRoot, root -> {
            resolutions.incrementAndGet();
            return Set.of("PlayerUpdateReliable");
        });
        Set<String> again = cache.get(firstRoot, root -> {
            resolutions.incrementAndGet();
            return Set.of("Other");
        });

        assertThat(again).as("same config tree reuses the cached set").isSameAs(first);
        assertThat(resolutions).hasValue(1);
    }

    @Test
    void replacingTheConfigurationTreeInvalidatesTheCache() {
        OnAddIncomingHandler.PacketTypeCache cache = new OnAddIncomingHandler.PacketTypeCache();
        CommentedConfigurationNode firstRoot = CommentedConfigurationNode.root();
        CommentedConfigurationNode reloadedRoot = CommentedConfigurationNode.root();
        AtomicInteger resolutions = new AtomicInteger();

        assertThat(cache.get(firstRoot, root -> {
            resolutions.incrementAndGet();
            return Set.of("OldPacket");
        })).containsExactly("OldPacket");

        assertThat(cache.get(reloadedRoot, root -> {
            resolutions.incrementAndGet();
            return Set.of("NewPacket");
        })).as("a reloaded config tree rebuilds the set").containsExactly("NewPacket");
        assertThat(resolutions).hasValue(2);
    }
}
