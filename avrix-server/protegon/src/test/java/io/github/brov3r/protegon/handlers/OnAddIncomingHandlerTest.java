package io.github.brov3r.protegon.handlers;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the helpers used by the incoming packet logging handler.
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

    @Test
    void throttleStateIsIndependentPerConnectionAndPacketName() {
        OnAddIncomingHandler handler = new OnAddIncomingHandler();
        Object firstConnection = new Object();
        Object secondConnection = new Object();

        assertThat(handler.shouldLogAtInfo(firstConnection, "FirstPacket", 0L))
                .as("first packet from the first connection is emitted").isTrue();
        assertThat(handler.shouldLogAtInfo(secondConnection, "SecondPacket", 0L))
                .as("first packet from the second connection is emitted").isTrue();
        assertThat(handler.shouldLogAtInfo(firstConnection, "SecondPacket", 0L))
                .as("the same connection is throttled independently per packet name").isTrue();
        assertThat(handler.shouldLogAtInfo(secondConnection, "FirstPacket", 0L))
                .as("the same packet name is throttled independently per connection").isTrue();

        assertThat(handler.shouldLogAtInfo(firstConnection, "FirstPacket", 999L))
                .as("a repeat before the interval is suppressed").isFalse();
        assertThat(handler.shouldLogAtInfo(secondConnection, "SecondPacket", 999L)).isFalse();
        assertThat(handler.shouldLogAtInfo(firstConnection, "SecondPacket", 999L)).isFalse();
        assertThat(handler.shouldLogAtInfo(secondConnection, "FirstPacket", 999L)).isFalse();

        assertThat(handler.shouldLogAtInfo(firstConnection, "FirstPacket", 1_000L))
                .as("a repeat exactly at the interval boundary is accepted").isTrue();
        assertThat(handler.shouldLogAtInfo(secondConnection, "SecondPacket", 1_000L)).isTrue();
        assertThat(handler.shouldLogAtInfo(firstConnection, "SecondPacket", 1_000L)).isTrue();
        assertThat(handler.shouldLogAtInfo(secondConnection, "FirstPacket", 1_000L)).isTrue();
    }
}
