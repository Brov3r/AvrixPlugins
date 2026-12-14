package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.dialogue.DialogueService;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Default {@link CitizensApi} implementation delegating to the active game-thread service.
 */
public final class CitizensApiImpl implements CitizensApi {

    private final Supplier<CitizenService> service;
    private final DialogueRegistry dialogues;
    private final Supplier<DialogueService> dialogueService;
    private final InteractionRegistry interactions = new InteractionRegistry();
    private final RoutineRegistry routines = new RoutineRegistry();

    /**
     * Creates the API implementation bound to a service supplier and dialogue registry.
     *
     * @param service supplier returning the active citizen service, or null when unavailable
     * @param dialogues shared dialogue registry exposed to extensions
     * @throws NullPointerException if service or dialogues is null
     */
    public CitizensApiImpl(Supplier<CitizenService> service, DialogueRegistry dialogues) {
        this(service, dialogues, () -> null);
    }

    /**
     * Creates the API implementation bound to citizen and dialogue service suppliers.
     *
     * @param service supplier returning the active citizen service, or null when unavailable
     * @param dialogues shared dialogue registry exposed to extensions
     * @param dialogueService supplier returning the active dialogue service, or null when unavailable
     * @throws NullPointerException if service, dialogues, or dialogueService is null
     */
    public CitizensApiImpl(Supplier<CitizenService> service, DialogueRegistry dialogues,
                           Supplier<DialogueService> dialogueService) {
        this.service = Objects.requireNonNull(service, "service");
        this.dialogues = Objects.requireNonNull(dialogues, "dialogues");
        this.dialogueService = Objects.requireNonNull(dialogueService, "dialogueService");
    }

    /**
     * Checks whether the service supplier currently provides an active service.
     *
     * @return true when the world service is available, false otherwise
     */
    @Override
    public boolean ready() {
        return service.get() != null;
    }

    /**
     * Finds a citizen by identifier through the active service.
     *
     * @param id identifier of the citizen to find, may be null
     * @return matching citizen, or an empty result when unavailable, id is null, or absent
     */
    @Override
    public Optional<Citizen> find(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(current.get(id));
    }

    /**
     * Finds a citizen by display name ignoring case through the active service.
     *
     * @param name display name of the citizen to find, may be null
     * @return matching citizen, or an empty result when unavailable, name is null, or absent
     */
    @Override
    public Optional<Citizen> find(String name) {
        CitizenService current = service.get();
        if (current == null || name == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(current.find(name));
    }

    /**
     * Finds a citizen by temporary online identifier when visible to the viewer.
     *
     * @param id temporary online identifier of the citizen
     * @param viewer connection whose visibility scope is checked, may be null
     * @return visible citizen, or an empty result when unavailable, not visible, or arguments
     *         are invalid
     */
    @Override
    public Optional<Citizen> findVisibleByOnlineId(short id, UdpConnection viewer) {
        CitizenService current = service.get();
        if (current == null || viewer == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(current.findVisibleByOnlineId(id, viewer));
    }

    /**
     * Queries nearby citizens through the active service.
     *
     * @param x center x coordinate of the query
     * @param y center y coordinate of the query
     * @param radius half-size of the query square
     * @return immutable list of matching citizens, or an empty list when unavailable
     * @throws IllegalArgumentException if x or y is not finite while the service is available
     */
    @Override
    public List<Citizen> nearby(float x, float y, int radius) {
        CitizenService current = service.get();
        if (current == null) {
            return List.of();
        }
        return current.nearby(x, y, radius);
    }

    /**
     * Spawns a citizen through the active service.
     *
     * @param citizen citizen to spawn, may be null
     * @return true when spawned, false when citizen is null, rejected, or unavailable
     */
    @Override
    public boolean spawn(Citizen citizen) {
        CitizenService current = service.get();
        if (current == null || citizen == null) {
            return false;
        }
        return current.spawn(citizen);
    }

    /**
     * Orders a citizen to approach a tile on its current level through the active service.
     *
     * @param id identifier of the citizen to move, may be null
     * @param x x coordinate of the target tile to approach
     * @param y y coordinate of the target tile to approach
     * @return true when movement was accepted, false when unavailable, id is null, or rejected
     */
    @Override
    public boolean moveTo(UUID id, int x, int y) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.moveTo(id, x, y);
    }

    /**
     * Queues a private dialogue between a real player and a citizen through the active services.
     *
     * @param player real game player requesting the dialogue, may be null
     * @param npcId identifier of the citizen NPC to talk to, may be null
     * @return true when the dialogue start was queued, false when player or npcId is null, the
     *         citizen is unknown, or a service is unavailable
     */
    @Override
    public boolean startDialogue(IsoPlayer player, UUID npcId) {
        if (player == null || npcId == null) {
            return false;
        }
        CitizenService current = service.get();
        if (current == null) {
            return false;
        }
        DialogueService currentDialogues = dialogueService.get();
        if (currentDialogues == null) {
            return false;
        }
        Citizen citizen = current.get(npcId);
        if (citizen == null) {
            return false;
        }
        return currentDialogues.startDialogue(GameServer.getConnectionFromPlayer(player), player,
                citizen);
    }

    /**
     * Dismisses a citizen through the active service.
     *
     * @param id identifier of the citizen to dismiss, may be null
     * @return true when dismissed, false when unavailable, id is null, or unknown
     */
    @Override
    public boolean dismiss(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.dismiss(id);
    }

    /**
     * Returns the shared dialogue registry.
     *
     * @return dialogue registry exposed to extensions
     */
    @Override
    public DialogueRegistry dialogues() {
        return dialogues;
    }

    /**
     * Returns the shared interaction registry.
     *
     * @return interaction registry exposed to extensions
     */
    @Override
    public InteractionRegistry interactions() {
        return interactions;
    }

    /**
     * Returns the shared routine registry.
     *
     * @return routine registry exposed to extensions
     */
    @Override
    public RoutineRegistry routines() {
        return routines;
    }
}
