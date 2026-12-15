package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.api.CitizenActivity;
import org.junit.jupiter.api.Test;
import zombie.ai.State;
import zombie.ai.states.PlayerActionsState;
import zombie.ai.states.PlayerEmoteState;
import zombie.ai.states.PlayerGetUpState;
import zombie.ai.states.PlayerSitOnGroundState;
import zombie.network.fields.Variables;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for citizen activity packets and activity timeline lifecycle.
 */
class ActivityPacketTest {
    private static final short ONLINE_ID = 17;

    @Test
    void emoteActivitiesMapToVanillaEmoteStateAndParameters() {
        Map<CitizenActivity, String> emotes = Map.of(
                CitizenActivity.WAVE, "wavehi",
                CitizenActivity.WAVE_BYE, "wavebye",
                CitizenActivity.NOD, "yes",
                CitizenActivity.CLAP, "clap",
                CitizenActivity.THANK, "thankyou",
                CitizenActivity.THUMBS_UP, "thumbsup",
                CitizenActivity.STOP_GESTURE, "stop",
                CitizenActivity.SHOUT, "shout");

        for (Map.Entry<CitizenActivity, String> entry : emotes.entrySet()) {
            ActivityPacket enter = ActivityPacket.enter(entry.getKey(), ONLINE_ID, 1.5f, -2.5f, 1f);
            assertSame(PlayerEmoteState.instance(), enter.getState());
            assertEquals(State.Stage.Enter, enter.getStage());
            assertFalse(enter.substate());
            assertEquals(entry.getValue(), enter.param("emote"));
            assertEquals(Boolean.TRUE, enter.param("playing"));
            assertEquals("", enter.eventMap().get("EventEmote"));
            assertEquals(ONLINE_ID, enter.onlineId());
            assertEquals(1.5f, enter.getX(), 0f);
            assertEquals(-2.5f, enter.getY(), 0f);
            assertEquals(1f, enter.getZ(), 0f);

            ActivityPacket exit = ActivityPacket.exit(entry.getKey(), ONLINE_ID, 1.5f, -2.5f, 1f);
            assertSame(PlayerEmoteState.instance(), exit.getState());
            assertEquals(State.Stage.Exit, exit.getStage());
            assertFalse(exit.substate());
            assertEquals(entry.getValue(), exit.param("emote"));
            assertEquals(Boolean.FALSE, exit.param("playing"));
            assertTrue(exit.eventMap().isEmpty());
        }
    }

    @Test
    void actionActivitiesMapToSubstateVariablesHandModelsAndEvents() {
        assertAction(CitizenActivity.EAT, "EventEating", "", "", false,
                Map.of("PerformingAction", "Eat", "FoodType", "EatSmall"));
        assertAction(CitizenActivity.DRINK, "EventEating", "", "WaterBottle", true,
                Map.of("PerformingAction", "Drink", "FoodType", "bottle"));
        assertAction(CitizenActivity.WASH, "EventWashClothing", "Soap", "DishCloth_Hand", true,
                Map.of("PerformingAction", "ScrubClothWithSoap"));
        assertAction(CitizenActivity.LOOT, "EventLootItem", "", "", false,
                Map.of("PerformingAction", "Loot", "LootPosition", ""));
        assertAction(CitizenActivity.BANDAGE, "EventBandage", "", "", true,
                Map.of("PerformingAction", "Bandage", "BandageType", "LeftArm"));
    }

    @Test
    void sitActivityUsesSitStateAndGetUpExit() {
        ActivityPacket enter = ActivityPacket.enter(CitizenActivity.SIT, ONLINE_ID, 3f, 4f, 0f);
        assertSame(PlayerSitOnGroundState.instance(), enter.getState());
        assertEquals(State.Stage.Enter, enter.getStage());
        assertFalse(enter.substate());
        assertEquals("Idle", enter.param("sitgroundanim"));
        assertEquals("", enter.eventMap().get("EventSitOnGround"));

        ActivityPacket exit = ActivityPacket.exit(CitizenActivity.SIT, ONLINE_ID, 3f, 4f, 0f);
        assertSame(PlayerGetUpState.instance(), exit.getState());
        assertEquals(State.Stage.Enter, exit.getStage());
        assertFalse(exit.substate());
        assertEquals(Boolean.TRUE, exit.param("force"));
        assertEquals(Boolean.FALSE, exit.param("moving"));
        assertNull(exit.param("sitgroundanim"));
        assertTrue(exit.eventMap().isEmpty());
    }

    @Test
    void rejectsDoorAndNullActivities() {
        assertThrows(IllegalArgumentException.class,
                () -> ActivityPacket.enter(CitizenActivity.OPEN_DOOR, ONLINE_ID, 0f, 0f, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> ActivityPacket.exit(CitizenActivity.CLOSE_DOOR, ONLINE_ID, 0f, 0f, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> ActivityPacket.enter((CitizenActivity) null, ONLINE_ID, 0f, 0f, 0f));
        assertFalse(ActivityTimeline.validActivity(CitizenActivity.OPEN_DOOR));
        assertFalse(ActivityTimeline.validActivity(CitizenActivity.CLOSE_DOOR));
        assertFalse(ActivityTimeline.validActivity(null));
        assertTrue(ActivityTimeline.validActivity(CitizenActivity.BANDAGE));
        assertTrue(ActivityTimeline.validActivity(CitizenActivity.STOP_GESTURE));
        assertTrue(ActivityTimeline.validActivity(CitizenActivity.SHOUT));
    }

    @Test
    void timelineValidatesDurationConcurrencyExpiryAndReentry() {
        UUID id = UUID.randomUUID();
        ActivityTimeline timeline = new ActivityTimeline();

        assertFalse(timeline.play(id, CitizenActivity.WAVE, 249L, 1_000L));
        assertFalse(timeline.play(id, CitizenActivity.WAVE, 600_001L, 1_000L));
        assertFalse(timeline.play(id, CitizenActivity.OPEN_DOOR, 1_000L, 1_000L));
        assertFalse(timeline.play(id, CitizenActivity.CLOSE_DOOR, 1_000L, 1_000L));
        assertFalse(timeline.play(null, CitizenActivity.WAVE, 1_000L, 1_000L));
        assertFalse(timeline.play(id, null, 1_000L, 1_000L));
        assertFalse(timeline.performing(id));

        assertTrue(timeline.play(id, CitizenActivity.WAVE, 250L, 1_000L));
        assertTrue(timeline.performing(id));
        assertEquals(CitizenActivity.WAVE, timeline.activity(id));
        assertFalse(timeline.play(id, CitizenActivity.NOD, 250L, 1_000L));
        assertTrue(timeline.expire(1_249L).isEmpty());
        assertTrue(timeline.performing(id));

        List<ActivityTimeline.ExpiredActivity> expired = timeline.expire(1_250L);
        assertEquals(1, expired.size());
        assertEquals(id, expired.get(0).id());
        assertEquals(CitizenActivity.WAVE, expired.get(0).activity());
        assertFalse(timeline.performing(id));
        assertTrue(timeline.expire(1_250L).isEmpty());

        assertTrue(timeline.play(id, CitizenActivity.BANDAGE, 600_000L, 2_000L));
        assertTrue(timeline.stop(id));
        assertFalse(timeline.stop(id));
        assertFalse(timeline.performing(id));
        assertTrue(timeline.expire(602_000L).isEmpty());

        assertTrue(timeline.play(id, CitizenActivity.STOP_GESTURE, 250L, 5_000L));
        assertTrue(timeline.performing(id));
        assertEquals(1, timeline.expire(5_250L).size());
        assertFalse(timeline.performing(id));
        assertTrue(timeline.play(id, CitizenActivity.SHOUT, 250L, 6_000L));
        assertTrue(timeline.performing(id));
    }

    private static void assertAction(CitizenActivity activity, String event, String primary,
                                     String secondary, boolean override,
                                     Map<String, String> expectedVariables) {
        ActivityPacket enter = ActivityPacket.enter(activity, ONLINE_ID, 7f, 8f, 2f);
        assertSame(PlayerActionsState.instance(), enter.getState());
        assertEquals(State.Stage.Enter, enter.getStage());
        assertTrue(enter.substate());
        assertEquals(State.Stage.Enter, enter.param("stage"));
        assertEquals(Boolean.FALSE, enter.param("sitonground"));
        assertEquals(primary, enter.param("primary"));
        assertEquals(secondary, enter.param("secondary"));
        assertEquals(Boolean.valueOf(override), enter.param("override"));
        assertEquals(Float.valueOf(1.0f), enter.param("reload_speed"));
        Variables variables = assertInstanceOf(Variables.class, enter.param("variables"));
        assertEquals(expectedVariables, variables.get());
        assertEquals("", enter.eventMap().get(event));

        ActivityPacket exit = ActivityPacket.exit(activity, ONLINE_ID, 7f, 8f, 2f);
        assertSame(PlayerActionsState.instance(), exit.getState());
        assertEquals(State.Stage.Exit, exit.getStage());
        assertTrue(exit.substate());
        assertEquals(expectedVariables, assertInstanceOf(Variables.class, exit.param("variables")).get());
        assertNotSame(enter.param("variables"), exit.param("variables"));
        assertNotSame(enter.eventMap(), exit.eventMap());
        assertTrue(exit.eventMap().isEmpty());
    }
}
