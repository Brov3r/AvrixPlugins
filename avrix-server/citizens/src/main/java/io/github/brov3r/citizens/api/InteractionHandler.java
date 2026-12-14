package io.github.brov3r.citizens.api;

/**
 * Handler for incoming player interactions with citizen NPCs.
 */
@FunctionalInterface
public interface InteractionHandler {

    /**
     * Handles one incoming interaction with a citizen NPC.
     * <p>
     * Return {@code true} only when the interaction was fully handled and vanilla packet
     * processing must be cancelled. Return {@code false} to let vanilla processing continue.
     *
     * @param interaction immutable interaction data, never null
     * @return true when the interaction is already handled, false to fall back to vanilla handling
     */
    boolean handle(CitizenInteraction interaction);
}
