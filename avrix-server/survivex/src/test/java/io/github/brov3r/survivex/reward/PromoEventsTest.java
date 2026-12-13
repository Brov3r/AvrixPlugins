package io.github.brov3r.survivex.reward;

import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the promotional redemption events routed through the real Avrix event bus.
 */
class PromoEventsTest {

    private final List<String> standard = new ArrayList<>();
    private final List<String> custom = new ArrayList<>();

    @BeforeEach
    void setUp() {
        standard.clear();
        custom.clear();
        EventManager.register(this, this);
    }

    @AfterEach
    void tearDown() {
        EventManager.unregisterAll(this);
    }

    @Test
    void defaultCodePublishesTheStandardEventOnceWithTheConfiguredCase() {
        PromoCode code = PromoCode.parse("MiXeD", CommentedConfigurationNode.root());

        assertTrue(PromoCommands.publish(code, null));

        assertEquals(List.of("MiXeD"), standard);
        assertTrue(custom.isEmpty());
    }

    @Test
    void explicitlyMatchingEventNameIsNotPublishedTwice() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("event").raw("SurviveX_PromoRedeemed");
        node.node("reward", "kit").raw("starter");
        PromoCode code = PromoCode.parse("UPper", node);

        assertTrue(PromoCommands.publish(code, null));

        assertEquals(List.of("UPper"), standard);
        assertTrue(custom.isEmpty());
    }

    @Test
    void differingEventNameIsPublishedTogetherWithTheStandardEvent() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("event").raw("ExtraPromo");
        PromoCode code = PromoCode.parse("KeepCase", node);

        assertTrue(PromoCommands.publish(code, null));

        assertEquals(List.of("KeepCase"), standard);
        assertEquals(List.of("KeepCase"), custom);
    }

    @SubscribeEvent("SurviveX_PromoRedeemed")
    private void onStandard(IsoPlayer player, String code) {
        standard.add(code);
    }

    @SubscribeEvent("ExtraPromo")
    private void onCustom(IsoPlayer player, String code) {
        custom.add(code);
    }
}
