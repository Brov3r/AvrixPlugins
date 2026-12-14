package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueContext;
import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import io.github.brov3r.citizens.api.DialogueProvider;

import java.util.List;

/**
 * Built-in simple dialogue provider registered under {@code citizens:default}.
 * <p>
 * The provider offers neutral English options with English and Russian phrase aliases so NPCs
 * without an explicit binding remain talkable until configuration replaces it.
 */
final class DefaultDialogueProvider implements DialogueProvider {

    private static final DialoguePage INITIAL_PAGE = DialoguePage.withOptions(
            "Hello, traveler. How can I help you?",
            List.of(
                    new DialogueOption(
                            "Ask for directions",
                            "directions",
                            List.of("directions", "where is", "how do i get there",
                                    "подскажи дорогу", "как пройти",
                                    "где находится")),
                    new DialogueOption(
                            "Goodbye",
                            "goodbye",
                            List.of("goodbye", "bye", "leave",
                                    "пока", "до свидания", "прощай"))));

    /**
     * Creates the default provider.
     */
    DefaultDialogueProvider() {
    }

    /**
     * Returns the initial page offered to any player who starts a default dialogue.
     *
     * @return immutable initial dialogue page
     */
    DialoguePage initialPage() {
        return INITIAL_PAGE;
    }

    /**
     * Produces the next page for the built-in simple conversation.
     *
     * @param context dialogue context with the real player and citizen NPC
     * @param key selected option key or action identifier, empty initially
     * @param input free-form player input, blank when an option was selected
     * @return next dialogue page
     */
    @Override
    public DialoguePage respond(DialogueContext context, String key, String input) {
        if (key == null || key.isEmpty()) {
            return INITIAL_PAGE;
        }
        return switch (key) {
            case "directions" -> DialoguePage.terminal(
                    "I only know the roads around here, friend.");
            case "goodbye" -> DialoguePage.terminal(
                    "Take care out there.");
            default -> DialoguePage.terminal(
                    "Take care out there.");
        };
    }
}
