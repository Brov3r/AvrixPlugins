package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import zombie.characters.IsoPlayer;

import java.util.Objects;

/**
 * Immutable context of a dialogue interaction between a real player and a citizen NPC.
 * <p>
 * The player must be an actual game player, not a citizen NPC representation. Contexts must be
 * created and consumed on the game thread. The citizen profile is immutable.
 *
 * @param player real game player participating in the dialogue, never null
 * @param npc citizen NPC participating in the dialogue, never null
 */
public record DialogueContext(IsoPlayer player, Citizen npc) {

    /**
     * Creates a validated dialogue context.
     *
     * @param player real game player participating in the dialogue
     * @param npc citizen NPC participating in the dialogue
     * @throws NullPointerException if player or npc is null
     */
    public DialogueContext {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(npc, "npc");
    }
}
