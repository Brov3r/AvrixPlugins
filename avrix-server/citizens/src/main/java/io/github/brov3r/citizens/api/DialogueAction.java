package io.github.brov3r.citizens.api;

/**
 * Action executed when a player supplies dialogue input for a registered identifier.
 */
@FunctionalInterface
public interface DialogueAction {

    /**
     * Executes the action for the given dialogue context and player input.
     *
     * @param context dialogue context with the real player and citizen NPC
     * @param input player input text supplied for the action, may be empty
     * @return true when the action was handled successfully, false otherwise
     */
    boolean execute(DialogueContext context, String input);
}
