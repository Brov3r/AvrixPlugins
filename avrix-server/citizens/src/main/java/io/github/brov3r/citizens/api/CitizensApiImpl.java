package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.dialogue.DialogueService;
import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;

import java.util.List;
import java.util.Map;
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
     * Stops the current movement of a citizen through the active service.
     *
     * @param id identifier of the citizen to stop, may be null
     * @return true when the stop request was accepted, false when unavailable, id is null, or the
     *         citizen is unknown
     */
    @Override
    public boolean stop(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.stopById(id);
    }

    /**
     * Sets the facing angle of a citizen through the active service.
     *
     * @param id identifier of the citizen to turn, may be null
     * @param angle finite facing angle in radians
     * @return true when the facing was accepted, false when unavailable, id is null, the citizen
     *         is unknown, or the angle is rejected
     */
    @Override
    public boolean face(UUID id, float angle) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.faceById(id, angle);
    }

    /**
     * Sets the movement gait of a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param gait new movement gait, may be null
     * @return true when the gait was set, false when unavailable, an argument is null, or the
     *         change is rejected
     */
    @Override
    public boolean setGait(UUID id, Gait gait) {
        CitizenService current = service.get();
        if (current == null || id == null || gait == null) {
            return false;
        }
        return current.setGait(id, gait);
    }

    /**
     * Sets whether a citizen can die through the active service.
     * <p>
     * Temporary citizens can be made mortal only when {@code population.mortal} is explicitly
     * {@code true}.
     *
     * @param id identifier of the citizen, may be null
     * @param mortal whether the citizen can die
     * @return true when mortality was updated, false when unavailable, id is null, the citizen is
     *         temporary and {@code population.mortal} is not enabled, or the change is rejected
     */
    @Override
    public boolean setMortal(UUID id, boolean mortal) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.setMortal(id, mortal);
    }

    /**
     * Sets whether zombies are attracted to a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param visible whether the citizen is visible to zombies
     * @return true when zombie visibility was updated, false when unavailable, id is null, or the
     *         change is rejected
     */
    @Override
    public boolean setZombieVisible(UUID id, boolean visible) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.setZombieVisible(id, visible);
    }

    /**
     * Replaces the appearance of a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param seed nonnegative appearance seed
     * @param clothing clothing identifiers, may be null
     * @param hand held item identifier or an empty string, may be null
     * @return true when the appearance was updated, false when unavailable, an argument is null
     *         or invalid, or the change is rejected
     */
    @Override
    public boolean setAppearance(UUID id, int seed, List<String> clothing, String hand) {
        CitizenService current = service.get();
        if (current == null || id == null || clothing == null || hand == null) {
            return false;
        }
        return current.setAppearance(id, seed, clothing, hand);
    }

    /**
     * Makes a citizen follow a real player through the active service.
     *
     * @param id identifier of the following citizen, may be null
     * @param player real player to follow, may be null
     * @return true when following was started, false when unavailable, an argument is null, or
     *         the request is rejected
     */
    @Override
    public boolean follow(UUID id, IsoPlayer player) {
        CitizenService current = service.get();
        if (current == null || id == null || player == null) {
            return false;
        }
        return current.follow(id, player);
    }

    /**
     * Stops following for a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the stop-following request was accepted, false when unavailable, id is
     *         null, or the citizen is unknown
     */
    @Override
    public boolean stopFollowing(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.stopFollowing(id);
    }

    /**
     * Checks whether a citizen is currently following through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is following, false when unavailable, id is null, unknown, or
     *         not following
     */
    @Override
    public boolean following(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.following(id);
    }

    /**
     * Orders a citizen to approach a tile through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param x x coordinate of the target tile
     * @param y y coordinate of the target tile
     * @return true when the approach was accepted, false when unavailable, id is null, or the
     *         request is rejected
     */
    @Override
    public boolean approach(UUID id, int x, int y) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.approach(id, x, y);
    }

    /**
     * Stores a namespaced memory value for a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key namespaced memory key, may be null
     * @param value memory value to store, may be null
     * @param ttlSeconds lifetime in seconds, or zero for no expiry
     * @return true when the value was stored, false when unavailable, an argument is null or
     *         invalid, the citizen is unknown, or the cap is reached
     */
    @Override
    public boolean remember(UUID id, String playerKey, String key, String value,
                            long ttlSeconds) {
        CitizenService current = service.get();
        if (current == null || id == null || playerKey == null || key == null || value == null) {
            return false;
        }
        return current.remember(id, playerKey, key, value, ttlSeconds);
    }

    /**
     * Recalls a stored memory value for a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key namespaced memory key, may be null
     * @return stored value, or an empty result when unavailable, invalid, absent, or expired
     */
    @Override
    public Optional<String> recall(UUID id, String playerKey, String key) {
        CitizenService current = service.get();
        if (current == null || id == null || playerKey == null || key == null) {
            return Optional.empty();
        }
        Optional<String> recalled = current.recall(id, playerKey, key);
        return recalled == null ? Optional.empty() : recalled;
    }

    /**
     * Removes a stored memory value for a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key namespaced memory key, may be null
     * @return true when a matching entry was removed, false when unavailable, invalid, absent, or
     *         the citizen is unknown
     */
    @Override
    public boolean forget(UUID id, String playerKey, String key) {
        CitizenService current = service.get();
        if (current == null || id == null || playerKey == null || key == null) {
            return false;
        }
        return current.forget(id, playerKey, key);
    }

    /**
     * Starts a citizen activity through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param activity activity to perform, may be null
     * @param target explicit world target for real actions, or null for visual simulations
     * @param real whether real world effects are requested
     * @param durationMillis requested duration in milliseconds, or zero for the configured default
     * @return simulation, performed or refused activity result
     */
    @Override
    public ActivityResult perform(UUID id, CitizenActivity activity, ActivityTarget target,
                                  boolean real, long durationMillis) {
        CitizenService current = service.get();
        if (current == null || id == null || activity == null) {
            return ActivityResult.REFUSED;
        }
        ActivityResult result = current.perform(id, activity, target, real, durationMillis);
        return result == null ? ActivityResult.REFUSED : result;
    }

    /**
     * Stops the current activity of a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the stop-activity request was accepted, false when unavailable, id is
     *         null, or the citizen is unknown
     */
    @Override
    public boolean stopActivity(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.stopActivity(id);
    }

    /**
     * Checks whether a citizen is currently performing an activity through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is performing an activity, false when unavailable, id is null,
     *         unknown, or idle
     */
    @Override
    public boolean performing(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.performing(id);
    }

    /**
     * Returns a detached snapshot of real looted item identifiers held by a citizen.
     *
     * @param id identifier of the citizen, may be null
     * @return immutable snapshot of looted item identifiers, or an empty list when unavailable, id
     *         is null, the citizen is unknown, or no items are held
     */
    @Override
    public List<Integer> inventory(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return List.of();
        }
        List<Integer> inventory = current.inventory(id);
        return inventory == null ? List.of() : inventory;
    }

    /**
     * Resolves the effective personality identifier through the active service.
     *
     * @param npcId identifier of the citizen, may be null
     * @return effective personality identifier, or an empty result when unavailable, npcId is
     *         null, the citizen is unknown, or no profile resolves
     */
    @Override
    public Optional<String> personality(UUID npcId) {
        CitizenService current = service.get();
        if (current == null || npcId == null) {
            return Optional.empty();
        }
        Optional<String> personality = current.personality(npcId);
        return personality == null ? Optional.empty() : personality;
    }

    /**
     * Assigns an explicit registered personality profile through the active service.
     *
     * @param npcId     identifier of the citizen, may be null
     * @param profileId registered lowercase namespaced personality identifier, may be null
     * @return true when assigned, false when unavailable, arguments are null, or assignment is
     *         rejected
     */
    @Override
    public boolean setPersonality(UUID npcId, String profileId) {
        CitizenService current = service.get();
        if (current == null || npcId == null || profileId == null) {
            return false;
        }
        return current.setPersonality(npcId, profileId);
    }

    /**
     * Clears the explicit personality assignment through the active service.
     *
     * @param npcId identifier of the citizen, may be null
     * @return true when cleared, false when unavailable, npcId is null, or the citizen is unknown
     */
    @Override
    public boolean resetPersonality(UUID npcId) {
        CitizenService current = service.get();
        if (current == null || npcId == null) {
            return false;
        }
        return current.resetPersonality(npcId);
    }

    /**
     * Returns immutable definitions of all registered personality profiles.
     *
     * @return immutable definitions map, or an empty map when the service is unavailable
     */
    @Override
    public Map<String, ConfigurationNode> personalities() {
        CitizenService current = service.get();
        if (current == null) {
            return Map.of();
        }
        Map<String, ConfigurationNode> definitions = current.personalities();
        return definitions == null ? Map.of() : definitions;
    }

    /**
     * Registers or updates a dynamic personality profile through the active service.
     *
     * @param owner      object that owns the registration, compared by identity, may be null
     * @param id         lowercase namespaced personality identifier, may be null
     * @param definition YAML configuration node describing the profile fields, may be null
     * @return true when registered or updated, false when unavailable, arguments are null, or the
     *         registration is rejected
     */
    @Override
    public boolean registerPersonality(Object owner, String id, ConfigurationNode definition) {
        CitizenService current = service.get();
        if (current == null || owner == null || id == null || definition == null) {
            return false;
        }
        return current.registerPersonality(owner, id, definition);
    }

    /**
     * Removes every dynamic personality profile registered by the given owner.
     *
     * @param owner object whose dynamic personality profiles are removed, compared by identity,
     *              may be null
     * @return number of removed definitions, or zero when unavailable or owner is null
     */
    @Override
    public int unregisterPersonalities(Object owner) {
        CitizenService current = service.get();
        if (current == null || owner == null) {
            return 0;
        }
        return current.unregisterPersonalities(owner);
    }

    /**
     * Orders a directed strike against a zombie through the active service.
     *
     * @param id identifier of the attacking citizen, may be null
     * @param target zombie to strike, may be null
     * @return true when the strike was performed, false when unavailable, an argument is null, or
     *         the strike is rejected
     */
    @Override
    public boolean attackZombie(UUID id, IsoZombie target) {
        CitizenService current = service.get();
        if (current == null || id == null || target == null) {
            return false;
        }
        return current.attackZombie(id, target);
    }

    /**
     * Orders a directed strike against a confirmed hostile player through the active service.
     *
     * @param id identifier of the attacking citizen, may be null
     * @param aggressor recently confirmed hostile player, may be null
     * @return true when the strike was performed, false when unavailable, an argument is null, or
     *         the strike is rejected
     */
    @Override
    public boolean attackPlayer(UUID id, IsoPlayer aggressor) {
        CitizenService current = service.get();
        if (current == null || id == null || aggressor == null) {
            return false;
        }
        return current.attackPlayer(id, aggressor);
    }

    /**
     * Orders a directed strike against another citizen through the active service.
     *
     * @param id identifier of the attacking citizen, may be null
     * @param targetId identifier of the target citizen, may be null
     * @return true when the strike was performed, false when unavailable, an argument is null, or
     *         the strike is rejected
     */
    @Override
    public boolean attackCitizen(UUID id, UUID targetId) {
        CitizenService current = service.get();
        if (current == null || id == null || targetId == null || id.equals(targetId)) {
            return false;
        }
        return current.attackCitizen(id, targetId);
    }

    /**
     * Assigns a session guard post through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @param x x coordinate of the guard post center tile
     * @param y y coordinate of the guard post center tile
     * @param z vertical floor of the guard post
     * @param radius guard radius in tiles between 1 and 8 inclusive
     * @return true when the guard post was assigned, false when unavailable, id is null, the
     *         radius is out of range, or the assignment is rejected
     */
    @Override
    public boolean guard(UUID id, int x, int y, int z, int radius) {
        CitizenService current = service.get();
        if (current == null || id == null || radius < 1 || radius > 8) {
            return false;
        }
        return current.guard(id, x, y, z, radius);
    }

    /**
     * Clears the session guard post of a citizen through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @return true when a guard post was cleared, false when unavailable, id is null, or no guard
     *         post was assigned
     */
    @Override
    public boolean clearGuard(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.clearGuard(id);
    }

    /**
     * Checks whether a citizen is under automatic recovery treatment through the active service.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is under recovery treatment, false when unavailable, id is
     *         null, or recovery is not active
     */
    @Override
    public boolean healing(UUID id) {
        CitizenService current = service.get();
        if (current == null || id == null) {
            return false;
        }
        return current.healing(id);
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
