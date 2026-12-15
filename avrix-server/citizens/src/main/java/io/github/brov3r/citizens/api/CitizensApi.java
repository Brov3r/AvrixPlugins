package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Public service contract through which server extensions inspect and control citizens.
 * <p>
 * The service is registered on initialization and becomes ready once the world citizens
 * service has been published. Calls made before readiness or after shutdown return empty
 * results or {@code false} and never throw because the service is unavailable. Methods that
 * interact with the world or game entities must be invoked on the game thread, for example
 * through the Avrix tick scheduler.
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
     * Stops the current movement and navigation of a citizen.
     * <p>
     * The default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen to stop, may be null
     * @return true when the stop request was accepted, false when the citizen is unknown, id is
     *         null, or the service is unavailable
     */
    default boolean stop(UUID id) {
        return false;
    }

    /**
     * Sets the facing angle of a citizen in radians.
     * <p>
     * For dormant permanent citizens the updated facing is persisted with the citizen record. The
     * default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen to turn, may be null
     * @param angle finite facing angle in radians
     * @return true when the facing was accepted, false when the citizen is unknown, id is null,
     *         the angle is not finite, or the service is unavailable
     */
    default boolean face(UUID id, float angle) {
        return false;
    }

    /**
     * Sets the movement gait of a citizen.
     * <p>
     * The change replaces the stored citizen record and is persisted for permanent citizens. The
     * default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param gait new movement gait, may be null
     * @return true when the gait was set, false when the citizen is unknown, an argument is null,
     *         the change is rejected, or the service is unavailable
     */
    default boolean setGait(UUID id, Gait gait) {
        return false;
    }

    /**
     * Sets whether a citizen can die from lethal damage.
     * <p>
     * The change replaces the stored citizen record and is persisted for permanent citizens.
     * Temporary citizens can be made mortal only when {@code population.mortal} is explicitly
     * {@code true}; the default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param mortal whether the citizen can die
     * @return true when mortality was updated, false when the citizen is unknown, id is null,
     *         the change is rejected, or the service is unavailable
     */
    default boolean setMortal(UUID id, boolean mortal) {
        return false;
    }

    /**
     * Sets whether zombies are attracted to a citizen.
     * <p>
     * The change replaces the stored citizen record and is persisted for permanent citizens. The
     * default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param visible whether the citizen is visible to zombies
     * @return true when zombie visibility was updated, false when the citizen is unknown, id is
     *         null, the change is rejected, or the service is unavailable
     */
    default boolean setZombieVisible(UUID id, boolean visible) {
        return false;
    }

    /**
     * Replaces the appearance seed, clothing list and held item of a citizen.
     * <p>
     * The change replaces the stored citizen record and is persisted for permanent citizens. The
     * default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param seed nonnegative appearance seed
     * @param clothing clothing identifiers, may be null
     * @param hand held item identifier or an empty string, may be null
     * @return true when the appearance was updated, false when the citizen is unknown, an argument
     *         is null or invalid, the change is rejected, or the service is unavailable
     */
    default boolean setAppearance(UUID id, int seed, List<String> clothing, String hand) {
        return false;
    }

    /**
     * Makes a citizen follow the given real player.
     * <p>
     * The default implementation always returns {@code false}.
     *
     * @param id identifier of the following citizen, may be null
     * @param player real player to follow, may be null
     * @return true when following was started, false when the citizen or player is unknown or
     *         invalid, an argument is null, or the service is unavailable
     */
    default boolean follow(UUID id, IsoPlayer player) {
        return false;
    }

    /**
     * Stops following for a citizen.
     * <p>
     * The default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the stop-following request was accepted, false when the citizen is
     *         unknown, id is null, or the service is unavailable
     */
    default boolean stopFollowing(UUID id) {
        return false;
    }

    /**
     * Checks whether a citizen is currently following a player.
     * <p>
     * The default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is currently following, false when it is not, is unknown, id
     *         is null, or the service is unavailable
     */
    default boolean following(UUID id) {
        return false;
    }

    /**
     * Orders a citizen to approach an open tile adjacent to the target tile on its current level.
     * <p>
     * The target tile itself is never entered. The default implementation always returns
     * {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param x x coordinate of the target tile
     * @param y y coordinate of the target tile
     * @return true when the approach was accepted, false when the citizen is unknown, cannot move,
     *         id is null, or the service is unavailable
     */
    default boolean approach(UUID id, int x, int y) {
        return false;
    }

    /**
     * Stores a namespaced memory value for a citizen under a plugin player key.
     * <p>
     * The player key is stable and case-sensitive, must be non-blank and at most 128 characters.
     * The memory key must be a namespaced identifier of at most 96 characters, the value must be
     * non-null and at most 512 characters, and the time to live must be {@code 0} for no expiry or
     * between 1 and 31536000 seconds inclusive. Entries beyond the service cap are rejected. The
     * default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null or blank
     * @param key namespaced memory key, may be null
     * @param value memory value to store, may be null
     * @param ttlSeconds lifetime in seconds, or zero for no expiry
     * @return true when the value was stored, false when the citizen is unknown, an argument is
     *         invalid, the cap is reached, or the service is unavailable
     */
    default boolean remember(UUID id, String playerKey, String key, String value,
                             long ttlSeconds) {
        return false;
    }

    /**
     * Recalls a stored memory value for a citizen under a plugin player key.
     * <p>
     * The lookup is case-sensitive and requires the same player key and key used to remember the
     * value. Expired or absent entries produce an empty result. The default implementation always
     * returns an empty result.
     *
     * @param id identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key namespaced memory key, may be null
     * @return stored value, or an empty result when absent, expired, invalid, unknown, or the
     *         service is unavailable
     */
    default Optional<String> recall(UUID id, String playerKey, String key) {
        return Optional.empty();
    }

    /**
     * Removes a stored memory value for a citizen under a plugin player key.
     * <p>
     * The lookup is case-sensitive and requires the same player key and key used to remember the
     * value. The default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key namespaced memory key, may be null
     * @return true when a matching memory entry was removed, false when absent, invalid, unknown,
     *         or the service is unavailable
     */
    default boolean forget(UUID id, String playerKey, String key) {
        return false;
    }

    /**
     * Starts a citizen activity with the requested realism, target and duration.
     * <p>
     * The duration of {@code 0} selects the configured default duration, otherwise it must be
     * between 250 and 600000 milliseconds inclusive. Simulated visual activities require an active
     * audience observing the citizen; a dormant citizen without an active projection is always
     * refused, including visual-only requests and disabled-door actions. The request is simulated
     * and returns {@link ActivityResult#SIMULATED} when an active audience exists if {@code real}
     * is {@code false}, if the activity is visual only, or if the matching server opt-in flag is
     * disabled ({@code activities.allowConsumption} for {@link CitizenActivity#EAT},
     * {@link CitizenActivity#DRINK} and {@link CitizenActivity#WASH},
     * {@code activities.allowLoot} for {@link CitizenActivity#LOOT}, and
     * {@code activities.allowDoors} for {@link CitizenActivity#OPEN_DOOR} and
     * {@link CitizenActivity#CLOSE_DOOR}). World changes require {@code real} to be {@code true},
     * an explicit target and an enabled matching opt-in flag. If real effects are requested and
     * enabled, a missing or invalid target returns {@link ActivityResult#REFUSED}. Refused
     * requests must not leave phantom activity state or alter the citizen inventory. The default
     * implementation always returns {@link ActivityResult#REFUSED}.
     *
     * @param id identifier of the citizen, may be null
     * @param activity activity to perform, may be null
     * @param target explicit world target for real actions, or null for visual simulations
     * @param real whether real world effects are requested
     * @param durationMillis requested duration in milliseconds, or zero for the configured default
     * @return simulation, performed or refused activity result
     */
    default ActivityResult perform(UUID id, CitizenActivity activity, ActivityTarget target,
                                   boolean real, long durationMillis) {
        return ActivityResult.REFUSED;
    }

    /**
     * Simulates a citizen activity with no target, visual only and the configured default duration.
     * <p>
     * This convenience overload delegates to
     * {@link #perform(UUID, CitizenActivity, ActivityTarget, boolean, long)} with a null target,
     * {@code real} set to {@code false} and a zero duration. A dormant citizen without an active
     * audience is refused.
     *
     * @param id identifier of the citizen, may be null
     * @param activity activity to simulate, may be null
     * @return simulation, performed or refused activity result
     */
    default ActivityResult perform(UUID id, CitizenActivity activity) {
        return perform(id, activity, null, false, 0L);
    }

    /**
     * Stops the current activity of a citizen.
     * <p>
     * The default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the stop-activity request was accepted, false when the citizen is
     *         unknown, id is null, or the service is unavailable
     */
    default boolean stopActivity(UUID id) {
        return false;
    }

    /**
     * Checks whether a citizen is currently performing an activity.
     * <p>
     * The default implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is performing an activity, false otherwise or when the service
     *         is unavailable
     */
    default boolean performing(UUID id) {
        return false;
    }

    /**
     * Returns a detached snapshot of the real looted item identifiers held by a citizen.
     * <p>
     * The snapshot reflects only items actually looted during the current service lifetime and is
     * discarded when the citizen dies or is dismissed; configured loot is not included and the
     * snapshot is not persisted. The default implementation always returns an empty list.
     *
     * @param id identifier of the citizen, may be null
     * @return immutable snapshot of looted item identifiers, or an empty list when none are held,
     *         the citizen is unknown, id is null, or the service is unavailable
     */
    default List<Integer> inventory(UUID id) {
        return List.of();
    }

    /**
     * Resolves the effective personality identifier of a citizen.
     * <p>
     * The effective profile is resolved from the citizen's explicit assignment or configuration
     * fallbacks and can change without modifying the citizen record. This default implementation
     * always returns an empty result.
     *
     * @param npcId identifier of the citizen, may be null
     * @return effective lowercase namespaced personality identifier, or an empty result when the
     *         citizen is unknown, has no effective profile, npcId is null, or the service is
     *         unavailable
     */
    default Optional<String> personality(UUID npcId) {
        return Optional.empty();
    }

    /**
     * Assigns an explicitly registered personality profile to a citizen.
     * <p>
     * Profile identifiers are lowercase namespaced identifiers such as
     * {@code citizens:shopkeeper}. The assignment is validated against the currently registered
     * profiles, replaces the citizen record and is persisted for permanent citizens only. It
     * affects the next autonomous decision and never interrupts manual navigation or a climb.
     * Temporary profile changes are discarded when the temporary citizen is removed. This default
     * implementation always returns {@code false}.
     *
     * @param npcId     identifier of the citizen, may be null
     * @param profileId registered lowercase namespaced personality identifier, may be null
     * @return true when the profile was assigned, false when the service is unavailable, the
     *         citizen or profile is unknown, or an argument is null or invalid
     */
    default boolean setPersonality(UUID npcId, String profileId) {
        return false;
    }

    /**
     * Clears the explicit personality assignment of a citizen.
     * <p>
     * The change replaces the citizen record and is persisted for permanent citizens only. It
     * affects the next autonomous decision and never interrupts manual navigation or a climb.
     * This default implementation always returns {@code false}.
     *
     * @param npcId identifier of the citizen, may be null
     * @return true when the explicit assignment was cleared, false when the service is
     *         unavailable, the citizen is unknown, or npcId is null
     */
    default boolean resetPersonality(UUID npcId) {
        return false;
    }

    /**
     * Returns immutable definitions of all configured and registered personality profiles.
     * <p>
     * Definitions are defensive copies keyed by lowercase namespaced profile identifier, sorted
     * by identifier. Personality profiles and bindings use the following YAML shape under the
     * {@code personalities} section:
     * <pre>
     * personalities:
     *   bindings:                            # optional UUID or display-name to profile id
     *     Alice: "citizens:friendly"
     *   profiles:
     *     "citizens:friendly":
     *       weight: 20                       # optional 0-10000 selection weight
     *       dialogue: "citizens:friendly"    # optional namespaced dialogue provider id
     *       gait: walk                       # optional walk, run, sneak or auto
     *       wanderIntervalSeconds: 8         # optional 0-3600
     *       schedule:                        # optional routine interval list
     *         - steps:
     *             - wait: 5
     *       social:                          # optional social greeting settings
     *         radius: 4
     *         chance: 0.25
     *         cooldownSeconds: 60
     *       danger:                          # optional danger reaction settings
     *         reaction: pause                # ignore, pause or flee
     *         radius: 4
     *         distance: 6
     *         cooldownSeconds: 5
     *       combat:                          # optional combat overrides
     *         enabled: false
     *         selfDefense: true
     *         protectLeader: true
     *         allowPlayers: false
     *         allowCitizens: true
     *         ranged: true
     *         guardRadius: 0
     *         range: 8
     *         meleeDamage: 25
     *         rangedDamage: 15
     *         cooldownMillis: 1500
     *         retreatHealth: 25
     *       healing:                         # optional healing overrides
     *         enabled: false
     *         threshold: 90
     *         amount: 20
     *         safeRadius: 4
     *         shelterRadius: 6
     *         delayMillis: 5000
     *         durationMillis: 4000
     *         cooldownMillis: 30000
     * </pre>
     * Explicit citizen personality ids and bindings resolve before deterministic weighted
     * selection. Profile schedules are parsed only when automatic personalities are enabled;
     * dialogue bindings and profiles still resolve without automatic movement. Profile
     * {@code combat} and {@code healing} blocks inherit global settings and cannot enable a
     * behavior disabled globally. This default implementation always returns an empty map.
     *
     * @return immutable map of profile identifiers to defensive definition copies, or an empty map
     *         when the service is unavailable
     */
    default Map<String, ConfigurationNode> personalities() {
        return Map.of();
    }

    /**
     * Registers or updates a dynamic personality profile owned by the given object.
     * <p>
     * Ownership is tracked by object identity. The same owner may replace its own definition,
     * while profiles defined in configuration and definitions owned by another object are never
     * replaced or claimed. Ownership conflicts and invalid definitions are rejected without
     * changing the registry. The definition is a mapping using the profile fields shown in
     * {@link #personalities()} ({@code weight}, {@code dialogue}, {@code gait},
     * {@code wanderIntervalSeconds}, {@code schedule}, {@code social}, {@code danger},
     * {@code combat} and {@code healing}); the profile identifier is supplied separately and must
     * be a lowercase namespaced identifier
     * such as {@code example:guard}. The definition is snapshotted on registration, and
     * assignments made through {@link #setPersonality(UUID, String)} take effect on the next
     * autonomous decision without interrupting manual navigation or climbs. This default
     * implementation always returns {@code false}.
     *
     * @param owner      object that owns the registration, compared by identity, may be null
     * @param id         lowercase namespaced personality identifier, may be null
     * @param definition YAML configuration node containing the profile definition, may be null
     * @return true when the definition was registered or updated, false when the service is
     *         unavailable, an argument is null or invalid, the definition is invalid, or the
     *         identifier belongs to configuration or another owner
     */
    default boolean registerPersonality(Object owner, String id, ConfigurationNode definition) {
        return false;
    }

    /**
     * Removes every dynamic personality profile registered by the given owner.
     * <p>
     * Ownership is compared by object identity; profiles defined in configuration and profiles
     * owned by other objects are not removed. Existing citizen assignments keep their stored
     * identifiers and resolve to no profile after their definition is removed. This default
     * implementation always returns zero.
     *
     * @param owner object whose dynamic personality profiles are removed, compared by identity,
     *              may be null
     * @return number of removed profile definitions, or zero when the service is unavailable or
     *         owner is null
     */
    default int unregisterPersonalities(Object owner) {
        return 0;
    }

    /**
     * Orders a citizen to perform one directed strike against a zombie.
     * <p>
     * The strike succeeds only for an enabled, active citizen with combat configured, a live
     * target within range and line of sight, an expired attack cooldown, no active navigation at
     * all and no concurrent activity. Explicit strikes do not require automatic mode. Close or
     * ranged strikes are abstract RPG attacks and never consume held items or ammunition. A
     * successful strike publishes {@link CitizensEvents#ATTACKED} with the attacker snapshot. The
     * default implementation always returns {@code false}.
     *
     * @param id identifier of the attacking citizen, may be null
     * @param target zombie to strike, may be null
     * @return true when the strike was performed, false when the request is invalid, the citizen
     *         is unknown, disabled, busy, out of range, or the service is unavailable
     */
    default boolean attackZombie(UUID id, IsoZombie target) {
        return false;
    }

    /**
     * Orders a citizen to perform one directed strike against a recently confirmed hostile player.
     * <p>
     * The player must be a recently confirmed attacker of the citizen or its protected leader
     * within the last 10 seconds, PvP and citizen combat must be enabled, neither position may be
     * inside a safehouse, and the same range, line of sight, cooldown, no-navigation and activity
     * rules as {@link #attackZombie(UUID, IsoZombie)} apply. Explicit strikes do not require
     * automatic mode. Close or ranged strikes are abstract RPG attacks and never consume held
     * items or ammunition. A successful strike publishes {@link CitizensEvents#ATTACKED} with the
     * attacker snapshot. The default implementation always returns {@code false}.
     *
     * @param id identifier of the attacking citizen, may be null
     * @param aggressor player that was recently confirmed hostile, may be null
     * @return true when the strike was performed, false when the request is invalid, the citizen
     *         is unknown, disabled, busy, out of range, the player is not a confirmed hostile, or
     *         the service is unavailable
     */
    default boolean attackPlayer(UUID id, IsoPlayer aggressor) {
        return false;
    }

    /**
     * Orders a citizen to perform one directed strike against another citizen.
     * <p>
     * The target must exist, be mortal and be allowed by citizen combat configuration; the same
     * range, line of sight, cooldown, no-navigation, activity and automatic-mode rules as
     * {@link #attackZombie(UUID, IsoZombie)} apply. Close or ranged strikes are abstract RPG
     * attacks and never consume held items or ammunition. A successful strike publishes
     * {@link CitizensEvents#ATTACKED} with the attacker snapshot. The default implementation
     * always returns {@code false}.
     *
     * @param id identifier of the attacking citizen, may be null
     * @param targetId identifier of the citizen to strike, may be null
     * @return true when the strike was performed, false when the request is invalid, either
     *         citizen is unknown, the citizen is disabled or busy, the target is not vulnerable,
     *         or the service is unavailable
     */
    default boolean attackCitizen(UUID id, UUID targetId) {
        return false;
    }

    /**
     * Assigns a session-scoped guard post to an automatic citizen with combat enabled.
     * <p>
     * The post applies only on the supplied floor and covers a radius between 1 and 8 tiles
     * inclusive. The guard area is used to select zombies within the citizen's reach and line of
     * sight for automatic strikes; assigning a guard post never commands or changes the citizen's
     * movement. The assignment remains active after the citizen leaves the area and is not
     * persisted across sessions; temporary citizens lose it when removed. The default
     * implementation always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @param x x coordinate of the guard post center tile
     * @param y y coordinate of the guard post center tile
     * @param z vertical floor of the guard post
     * @param radius guard radius in tiles between 1 and 8 inclusive
     * @return true when the guard post was assigned, false when the request is invalid, the
     *         citizen is unknown, not automatic, has combat disabled, or the service is unavailable
     */
    default boolean guard(UUID id, int x, int y, int z, int radius) {
        return false;
    }

    /**
     * Clears the session guard post of a citizen.
     * <p>
     * After clearing, the citizen returns to its profile defaults. The default implementation
     * always returns {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @return true when a guard post was cleared, false when the request is invalid, the citizen
     *         is unknown, no guard post is assigned, or the service is unavailable
     */
    default boolean clearGuard(UUID id) {
        return false;
    }

    /**
     * Checks whether a citizen is currently undergoing automatic recovery treatment.
     * <p>
     * Automatic healing is available only to autonomous citizens that are not following a
     * leader, using the effective personality profile healing block or the global healing defaults
     * when no profile resolves. A completed heal that increases health publishes
     * {@link CitizensEvents#HEALED} with the updated snapshot; manual
     * {@link CitizenActivity#BANDAGE} activities are cosmetic and never heal, never start
     * recovery and never publish that event. The default implementation always returns
     * {@code false}.
     *
     * @param id identifier of the citizen, may be null
     * @return true when recovery treatment is currently active for the citizen, false when the
     *         citizen or recovery state is absent, the identifier is null, healing is unavailable,
     *         or the service is unavailable
     */
    default boolean healing(UUID id) {
        return false;
    }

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
