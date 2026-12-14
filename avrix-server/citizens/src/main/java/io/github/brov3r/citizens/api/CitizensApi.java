package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public service contract through which server extensions inspect and control citizens.
 * <p>
 * The service is registered on initialization and becomes ready once the world citizens
 * service has been published. Calls made before readiness or after shutdown return empty
 * results or {@code false} and never throw because the service is unavailable.
 */
public interface CitizensApi {

    /**
     * Checks whether the citizens service is currently published and available.
     *
     * @return true when the world service is ready, false before readiness or after shutdown
     */
    boolean ready();

    /**
     * Finds a citizen by its unique identifier.
     *
     * @param id identifier of the citizen to find, may be null
     * @return matching citizen, or an empty result when absent, id is null, or service is unavailable
     */
    Optional<Citizen> find(UUID id);

    /**
     * Finds a citizen by its display name ignoring case.
     *
     * @param name display name of the citizen to find, may be null
     * @return matching citizen, or an empty result when absent, name is null, or service is unavailable
     */
    Optional<Citizen> find(String name);

    /**
     * Finds a citizen by its temporary online identifier when it is visible to the viewer.
     *
     * @param id temporary online identifier of the citizen
     * @param viewer connection whose visibility scope is checked, may be null
     * @return visible citizen, or an empty result when absent, not visible, viewer is null, or
     *         service is unavailable
     */
    Optional<Citizen> findVisibleByOnlineId(short id, UdpConnection viewer);

    /**
     * Returns citizens located within the horizontal square around the given coordinates.
     * <p>
     * The vertical level is ignored and a negative radius matches no citizens.
     *
     * @param x center x coordinate of the query
     * @param y center y coordinate of the query
     * @param radius half-size of the query square
     * @return immutable list of matching citizens, or an empty list when service is unavailable
     * @throws IllegalArgumentException if x or y is not finite while the service is available
     */
    List<Citizen> nearby(float x, float y, int radius);

    /**
     * Adds a citizen created from the supplied immutable profile and position.
     *
     * @param citizen citizen to spawn, may be null
     * @return true when the citizen was spawned, false when citizen is null, rejected, or service is unavailable
     */
    boolean spawn(Citizen citizen);

    /**
     * Orders a citizen to move toward an open tile adjacent to the target tile on the citizen's
     * current level.
     * <p>
     * The target tile itself is never entered.
     *
     * @param id identifier of the citizen to move, may be null
     * @param x x coordinate of the target tile to approach
     * @param y y coordinate of the target tile to approach
     * @return true when movement was accepted, false when the citizen is unknown, cannot move,
     *         id is null, or service is unavailable
     */
    boolean moveTo(UUID id, int x, int y);

    /**
     * Queues a private dialogue between a real player and a citizen NPC.
     * <p>
     * The dialogue service validates the connection, distance, floor and visibility of the
     * citizen before starting the dialogue on the next game tick.
     *
     * @param player real game player requesting the dialogue, may be null
     * @param npcId identifier of the citizen NPC to talk to, may be null
     * @return true when the dialogue start was queued, false when player or npcId is null, the
     *         citizen is unknown, or the service is unavailable
     */
    boolean startDialogue(IsoPlayer player, UUID npcId);

    /**
     * Removes a citizen from the world and dismisses it.
     *
     * @param id identifier of the citizen to dismiss, may be null
     * @return true when the citizen was dismissed, false when unknown, id is null, or service is unavailable
     */
    boolean dismiss(UUID id);

    /**
     * Returns the shared dialogue registry used by extensions.
     *
     * @return non-null dialogue registry that remains valid for the plugin lifetime
     */
    DialogueRegistry dialogues();

    /**
     * Returns the shared interaction registry used by extensions.
     *
     * @return non-null interaction registry that remains valid for the plugin lifetime
     */
    InteractionRegistry interactions();

    /**
     * Returns the shared routine registry used by extensions.
     *
     * @return non-null routine registry that remains valid for the plugin lifetime
     */
    RoutineRegistry routines();
}
