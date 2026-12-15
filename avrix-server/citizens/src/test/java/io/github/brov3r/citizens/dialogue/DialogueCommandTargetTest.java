package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class DialogueCommandTargetTest {

    private static final String PREFIX = "NPC_";

    @Test
    void onlyTheWholeArgumentCanSelectAnotherVisibleCitizen() {
        Citizen alice = citizen(UUID.randomUUID(), "Alice");
        Citizen wanderer = citizen(UUID.randomUUID(), "Wanderer");
        Function<String, Citizen> lookup = name ->
                name.equalsIgnoreCase("Alice") ? alice : null;
        Predicate<Citizen> visible = citizen -> citizen.id().equals(alice.id());

        DialogueCommandTarget.Selection phrase = DialogueCommandTarget.select(
                "Alice hello", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.NONE, phrase.kind());

        DialogueCommandTarget.Selection bare = DialogueCommandTarget.select(
                "Alice", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.OTHER, bare.kind());
        assertSame(alice, bare.target());

        DialogueCommandTarget.Selection prefixed = DialogueCommandTarget.select(
                "NPC_Alice", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.OTHER, prefixed.kind());
        assertSame(alice, prefixed.target());

        DialogueCommandTarget.Selection unknown = DialogueCommandTarget.select(
                "Unknown", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.NONE, unknown.kind());
    }

    @Test
    void currentNameRedisplaysAndKnownInvisibleCitizenIsNotAnAnswer() {
        Citizen wanderer = citizen(UUID.randomUUID(), "Wanderer");
        Citizen alice = citizen(UUID.randomUUID(), "Alice");
        Function<String, Citizen> lookup = name -> {
            if (name.equalsIgnoreCase("Wanderer")) {
                return wanderer;
            }
            return name.equalsIgnoreCase("Alice") ? alice : null;
        };
        Predicate<Citizen> visible = citizen -> citizen.id().equals(wanderer.id());

        DialogueCommandTarget.Selection current = DialogueCommandTarget.select(
                "NPC_Wanderer", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.CURRENT, current.kind());
        assertSame(wanderer, current.target());

        DialogueCommandTarget.Selection invisible = DialogueCommandTarget.select(
                "Alice", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.UNAVAILABLE, invisible.kind());
        assertNull(invisible.target());
        assertEquals("Alice", invisible.name());

        DialogueCommandTarget.Selection phrase = DialogueCommandTarget.select(
                "Alice, hello", PREFIX, wanderer, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.NONE, phrase.kind());
        assertNull(phrase.target());
    }

    @Test
    void configuredPrefixAndExplicitHashInputsFollowTheirPriorityRules() {
        Citizen alice = citizen(UUID.randomUUID(), "Alice");
        Citizen literal = citizen(UUID.randomUUID(), "NPC_Alice");
        Function<String, Citizen> lookup = name -> {
            if (name.equalsIgnoreCase("Alice")) {
                return alice;
            }
            return name.equalsIgnoreCase("NPC_Alice") ? literal : null;
        };
        Predicate<Citizen> visible = citizen -> true;

        DialogueCommandTarget.Selection configured = DialogueCommandTarget.select(
                "Citizen_Alice", "Citizen_", null, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.OTHER, configured.kind());
        assertSame(alice, configured.target());

        DialogueCommandTarget.Selection collision = DialogueCommandTarget.select(
                "NPC_Alice", PREFIX, null, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.OTHER, collision.kind());
        assertSame(alice, collision.target());

        DialogueCommandTarget.Selection wrongPrefix = DialogueCommandTarget.select(
                "Citizen_Alice", PREFIX, null, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.NONE, wrongPrefix.kind());

        DialogueCommandTarget.Selection explicitInput = DialogueCommandTarget.select(
                "#> Alice", PREFIX, alice, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.NONE, explicitInput.kind());

        DialogueCommandTarget.Selection explicitChoice = DialogueCommandTarget.select(
                "#1", PREFIX, alice, lookup, visible);
        assertEquals(DialogueCommandTarget.Kind.NONE, explicitChoice.kind());
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 0f, 0f, 0, 0f, Gait.WALK);
    }
}
