package io.github.brov3r.protegon.modules;

import org.junit.jupiter.api.Test;
import zombie.GameWindow;
import zombie.worldMap.symbols.SymbolSaveData;
import zombie.worldMap.symbols.WorldMapTextSymbol;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies world map viewer caching, visibility decisions, and font-table filtering.
 */
class WorldMapPrivacyModuleTest {

    @Test
    void authorAffiliationsAreResolvedOncePerSnapshot() {
        WorldMapPrivacyModule.AuthorProfileCache cache =
                new WorldMapPrivacyModule.AuthorProfileCache();
        AtomicInteger factionLookups = new AtomicInteger();
        AtomicInteger safehouseLookups = new AtomicInteger();
        Function<String, Object> faction = author -> {
            factionLookups.incrementAndGet();
            return "faction:" + author;
        };
        Function<String, Object> safehouse = author -> {
            safehouseLookups.incrementAndGet();
            return "safehouse:" + author;
        };

        WorldMapPrivacyModule.AuthorProfile first = cache.resolve("alice", faction, safehouse);
        WorldMapPrivacyModule.AuthorProfile second = cache.resolve("alice", faction, safehouse);
        WorldMapPrivacyModule.AuthorProfile other = cache.resolve("bob", faction, safehouse);

        assertThat(second).as("same author reuses the cached profile").isSameAs(first);
        assertThat(first.faction()).isEqualTo("faction:alice");
        assertThat(first.safehouse()).isEqualTo("safehouse:alice");
        assertThat(other.faction()).isEqualTo("faction:bob");
        assertThat(factionLookups).as("one faction scan per author").hasValue(2);
        assertThat(safehouseLookups).as("one safehouse scan per author").hasValue(2);
    }

    @Test
    void visibilityUsesPrecomputedViewerOrExemption() {
        WorldMapPrivacyPolicy policy = new WorldMapPrivacyPolicy(
                true, true, true, true, true, true);
        WorldMapPrivacyPolicy.SymbolView shared = new WorldMapPrivacyPolicy.SymbolView(
                true, "alice", false, false, false, Set.of(), null, null);
        WorldMapPrivacyPolicy.SymbolView local = new WorldMapPrivacyPolicy.SymbolView(
                false, "", false, false, false, Set.of(), null, null);

        WorldMapPrivacyModule.ViewerSession author = new WorldMapPrivacyModule.ViewerSession(
                "alice", new WorldMapPrivacyPolicy.Viewer("alice", false, null, null), false);
        WorldMapPrivacyModule.ViewerSession other = new WorldMapPrivacyModule.ViewerSession(
                "bob", new WorldMapPrivacyPolicy.Viewer("bob", false, null, null), false);
        WorldMapPrivacyModule.ViewerSession exempt = new WorldMapPrivacyModule.ViewerSession(
                "bob", null, true);
        WorldMapPrivacyModule.ViewerSession anonymous = new WorldMapPrivacyModule.ViewerSession(
                "", null, false);

        assertThat(WorldMapPrivacyModule.canSee(policy, author, shared)).isTrue();
        assertThat(WorldMapPrivacyModule.canSee(policy, other, shared)).isFalse();
        assertThat(WorldMapPrivacyModule.canSee(policy, exempt, shared))
                .as("exempt recipient bypasses the policy without a viewer lookup")
                .isTrue();
        assertThat(WorldMapPrivacyModule.canSee(policy, anonymous, shared)).isFalse();
        assertThat(WorldMapPrivacyModule.canSee(policy, exempt, local))
                .as("private symbols are outside the snapshot filter")
                .isFalse();
    }

    @Test
    void fontTableUsesOnlyTheVisibleSymbolSubset() throws Exception {
        WorldMapTextSymbol visible = new WorldMapTextSymbol();
        visible.setLayerID("visible-layer");
        WorldMapTextSymbol hidden = new WorldMapTextSymbol();
        hidden.setLayerID("hidden-layer");

        SymbolSaveData saveData = new SymbolSaveData(251, 2);
        ByteBuffer buffer = ByteBuffer.allocate(256);
        WorldMapPrivacyModule.writeFontTable(buffer, saveData, List.of(visible));
        buffer.flip();

        int fonts = buffer.get() & 0xFF;
        assertThat(fonts).isEqualTo(1);
        assertThat(GameWindow.ReadString(buffer))
                .as("only the visible layer is serialized")
                .isEqualTo("visible-layer");
        assertThat(saveData.fontNameToIndex)
                .as("the same save context can serialize the visible symbol")
                .containsKey("visible-layer");
        assertThat(saveData.fontNameToIndex).doesNotContainKey("hidden-layer");
        assertThat(hidden.getLayerID()).isEqualTo("hidden-layer");
    }
}
