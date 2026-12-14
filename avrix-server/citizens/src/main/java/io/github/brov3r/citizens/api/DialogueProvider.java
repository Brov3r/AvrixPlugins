package io.github.brov3r.citizens.api;

/**
 * Provider that produces dialogue pages for a citizen conversation.
 */
@FunctionalInterface
public interface DialogueProvider {

    /**
     * Produces the next dialogue page for the given player and citizen.
     * <p>
     * For the initial page the key and input are both empty. After an option is selected the key
     * is the key of the previously displayed option and the input is blank. After free-form input
     * the key is the action identifier supplied by the previous page input field and the input is
     * the text entered by the player.
     *
     * @param context dialogue context with the real player and citizen NPC
     * @param key key of the selected option or action identifier for free input, empty initially
     * @param input player input for free-form actions, blank when an option was selected
     * @return next dialogue page to display
     */
    DialoguePage respond(DialogueContext context, String key, String input);
}
