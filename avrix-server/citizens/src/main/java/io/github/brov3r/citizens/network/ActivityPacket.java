package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.api.CitizenActivity;
import zombie.ai.State;
import zombie.ai.states.PlayerActionsState;
import zombie.ai.states.PlayerAimState;
import zombie.ai.states.PlayerEmoteState;
import zombie.ai.states.PlayerGetUpState;
import zombie.ai.states.PlayerSitOnGroundState;
import zombie.characters.IsoPlayer;
import zombie.network.fields.Variables;
import zombie.network.fields.character.CharacterID;
import zombie.network.packets.actions.StatePacket;
import zombie.scripting.objects.WeaponReloadType;

import java.util.Map;
import java.util.Objects;

/**
 * Builds visual-only vanilla state packets for citizen activities without mutating game state.
 *
 * <p>Fields inherited from {@link StatePacket} are populated directly so that server-side state
 * parameter hooks and character action effects never run for the detached citizen player.</p>
 */
final class ActivityPacket extends StatePacket {
    private static final String EVENT_EMOTE = "EventEmote";
    private static final String EVENT_EATING = "EventEating";
    private static final String EVENT_WASH = "EventWashClothing";
    private static final String EVENT_LOOT = "EventLootItem";
    private static final String EVENT_BANDAGE = "EventBandage";
    private static final String EVENT_SIT = "EventSitOnGround";
    private static final String EMOTE_WAVE = "wavehi";
    private static final String EMOTE_WAVE_BYE = "wavebye";
    private static final String EMOTE_NOD = "yes";
    private static final String EMOTE_CLAP = "clap";
    private static final String EMOTE_THANK = "thankyou";
    private static final String EMOTE_THUMBS_UP = "thumbsup";
    private static final String EMOTE_STOP = "stop";
    private static final String EMOTE_SHOUT = "shout";

    /**
     * Prevents direct instantiation; use the static packet factories.
     */
    private ActivityPacket() {
    }

    /**
     * Builds the entry packet for an activity on a detached citizen player.
     *
     * @param player detached citizen player providing network identifier and position
     * @param activity visual activity to encode
     * @return configured vanilla state packet ready to send
     * @throws NullPointerException if player is null
     * @throws IllegalArgumentException if the activity is null or cannot be represented
     */
    static ActivityPacket enter(IsoPlayer player, CitizenActivity activity) {
        Objects.requireNonNull(player, "player");
        return create(activity, false, player.getOnlineID(), player.getX(), player.getY(), player.getZ());
    }

    /**
     * Builds the exit packet for an activity on a detached citizen player.
     *
     * @param player detached citizen player providing network identifier and position
     * @param activity visual activity to end
     * @return configured vanilla state packet ready to send
     * @throws NullPointerException if player is null
     * @throws IllegalArgumentException if the activity is null or cannot be represented
     */
    static ActivityPacket exit(IsoPlayer player, CitizenActivity activity) {
        Objects.requireNonNull(player, "player");
        return create(activity, true, player.getOnlineID(), player.getX(), player.getY(), player.getZ());
    }

    /**
     * Builds the entry packet for a headless or detached representation.
     *
     * @param activity visual activity to encode
     * @param onlineId temporary network identifier of the citizen
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z coordinate
     * @return configured vanilla state packet ready to send
     * @throws IllegalArgumentException if the activity is null or cannot be represented
     */
    static ActivityPacket enter(CitizenActivity activity, short onlineId, float x, float y, float z) {
        return create(activity, false, onlineId, x, y, z);
    }

    /**
     * Builds the exit packet for a headless or detached representation.
     *
     * @param activity visual activity to end
     * @param onlineId temporary network identifier of the citizen
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z coordinate
     * @return configured vanilla state packet ready to send
     * @throws IllegalArgumentException if the activity is null or cannot be represented
     */
    static ActivityPacket exit(CitizenActivity activity, short onlineId, float x, float y, float z) {
        return create(activity, true, onlineId, x, y, z);
    }

    /**
     * Builds an aim or reload transition without overriding the equipped weapon models.
     *
     * @param pose active combat posture to enter or exit
     * @param exit true to end the posture, false to begin it
     * @param onlineId temporary network identifier of the citizen
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z coordinate
     * @param reloadType held weapon's animation, defaulting to handgun when null or unspecified
     * @return configured vanilla state packet ready to send
     * @throws IllegalArgumentException if the posture is null or idle
     */
    static ActivityPacket combat(CombatPosture pose, boolean exit, short onlineId,
                                 float x, float y, float z, WeaponReloadType reloadType) {
        if (pose == null || pose == CombatPosture.IDLE) {
            throw new IllegalArgumentException("Expected an active combat posture");
        }
        ActivityPacket packet = create(onlineId, x, y, z);
        if (pose == CombatPosture.AIM) {
            packet.state.set(PlayerAimState.instance());
            packet.stage = exit ? State.Stage.Exit : State.Stage.Enter;
            packet.isSubState = false;
            packet.params.delegate.put(PlayerAimState.AIM.getName(), Boolean.valueOf(!exit));
            packet.params.delegate.put(PlayerAimState.AIM_FLOOR.getName(), Boolean.FALSE);
            packet.params.delegate.put(PlayerAimState.AIM_FLOOR_DISTANCE.getName(), Float.valueOf(0f));
        } else {
            WeaponReloadType type = reloadType == null || reloadType == WeaponReloadType.NONE
                    ? WeaponReloadType.HANDGUN : reloadType;
            packet.configureAction(exit, null, "", "", false,
                    "PerformingAction", "Reload", "WeaponReloadType", type.toString());
        }
        return packet;
    }

    /**
     * Checks whether an activity is represented by the vanilla player actions state.
     *
     * <p>Only action-based activities require the client performing-action flag; emotes and
     * sitting use different states and must not set it.</p>
     *
     * @param activity activity to classify, may be null
     * @return true when the activity uses the player actions state, false otherwise
     */
    static boolean usesActionState(CitizenActivity activity) {
        if (activity == null) {
            return false;
        }
        return switch (activity) {
            case EAT, DRINK, WASH, LOOT, BANDAGE -> true;
            case WAVE, WAVE_BYE, NOD, CLAP, THANK, THUMBS_UP -> false;
            case SIT, OPEN_DOOR, CLOSE_DOOR, STOP_GESTURE, SHOUT -> false;
            default -> false;
        };
    }

    private static ActivityPacket create(CitizenActivity activity, boolean exit, short onlineId,
                                         float x, float y, float z) {
        if (activity == null) {
            throw new IllegalArgumentException("Activity must not be null");
        }
        ActivityPacket packet = create(onlineId, x, y, z);
        packet.configure(activity, exit);
        return packet;
    }

    private static ActivityPacket create(short onlineId, float x, float y, float z) {
        ActivityPacket packet = new ActivityPacket();
        packet.set(x, y, z);
        packet.characterId.set(onlineId, CharacterID.CharacterType.PLAYER);
        packet.params.wipe();
        packet.events.clear();
        packet.timestamp = System.nanoTime();
        return packet;
    }

    private void configure(CitizenActivity activity, boolean exit) {
        switch (activity) {
            case WAVE -> configureEmote(EMOTE_WAVE, exit);
            case WAVE_BYE -> configureEmote(EMOTE_WAVE_BYE, exit);
            case NOD -> configureEmote(EMOTE_NOD, exit);
            case CLAP -> configureEmote(EMOTE_CLAP, exit);
            case THANK -> configureEmote(EMOTE_THANK, exit);
            case THUMBS_UP -> configureEmote(EMOTE_THUMBS_UP, exit);
            case STOP_GESTURE -> configureEmote(EMOTE_STOP, exit);
            case SHOUT -> configureEmote(EMOTE_SHOUT, exit);
            case SIT -> configureSit(exit);
            case EAT -> configureAction(exit, EVENT_EATING, "", "", false,
                    "PerformingAction", "Eat", "FoodType", "EatSmall");
            case DRINK -> configureAction(exit, EVENT_EATING, "", "WaterBottle", true,
                    "PerformingAction", "Drink", "FoodType", "bottle");
            case WASH -> configureAction(exit, EVENT_WASH, "Soap", "DishCloth_Hand", true,
                    "PerformingAction", "ScrubClothWithSoap");
            case LOOT -> configureAction(exit, EVENT_LOOT, "", "", false,
                    "PerformingAction", "Loot", "LootPosition", "");
            case BANDAGE -> configureAction(exit, EVENT_BANDAGE, "", "", true,
                    "PerformingAction", "Bandage", "BandageType", "LeftArm");
            case OPEN_DOOR, CLOSE_DOOR -> throw new IllegalArgumentException(
                    "Door activity is not a visual state packet: " + activity);
            default -> throw new IllegalArgumentException("Unsupported citizen activity: " + activity);
        }
    }

    private void configureEmote(String emote, boolean exit) {
        this.state.set(PlayerEmoteState.instance());
        this.stage = exit ? State.Stage.Exit : State.Stage.Enter;
        this.isSubState = false;
        this.params.delegate.put("emote", emote);
        this.params.delegate.put("playing", Boolean.valueOf(!exit));
        if (!exit) {
            this.events.get().put(EVENT_EMOTE, "");
        }
    }

    private void configureAction(boolean exit, String event, String primary, String secondary,
                                 boolean override, String... animVariables) {
        this.state.set(PlayerActionsState.instance());
        this.stage = exit ? State.Stage.Exit : State.Stage.Enter;
        this.isSubState = true;
        Variables variables = new Variables();
        for (int index = 0; index + 1 < animVariables.length; index += 2) {
            variables.get().put(animVariables[index], animVariables[index + 1]);
        }
        this.params.delegate.put("stage", this.stage);
        this.params.delegate.put("sitonground", Boolean.FALSE);
        this.params.delegate.put("variables", variables);
        this.params.delegate.put("primary", primary);
        this.params.delegate.put("secondary", secondary);
        this.params.delegate.put("override", Boolean.valueOf(override));
        this.params.delegate.put("reload_speed", Float.valueOf(1.0f));
        if (!exit && event != null) {
            this.events.get().put(event, "");
        }
    }

    private void configureSit(boolean exit) {
        this.isSubState = false;
        if (exit) {
            this.state.set(PlayerGetUpState.instance());
            this.stage = State.Stage.Enter;
            this.params.delegate.put("force", Boolean.TRUE);
            this.params.delegate.put("moving", Boolean.FALSE);
            return;
        }
        this.state.set(PlayerSitOnGroundState.instance());
        this.stage = State.Stage.Enter;
        this.params.delegate.put("sitgroundanim", "Idle");
        this.events.get().put(EVENT_SIT, "");
    }

    /**
     * Returns whether the packet encodes a sub-state.
     *
     * @return true for sub-state packets, false for full-state packets
     */
    boolean substate() {
        return this.isSubState;
    }

    /**
     * Returns the encoded online identifier of the citizen.
     *
     * @return temporary network identifier encoded in the packet
     */
    short onlineId() {
        return this.characterId.getID();
    }

    /**
     * Returns one encoded state parameter by name.
     *
     * @param name parameter key
     * @return raw parameter value, or null when absent
     */
    Object param(String name) {
        return this.params.delegate.get(name);
    }

    /**
     * Returns the encoded action events map.
     *
     * @return mutable event map owned by this packet
     */
    Map<String, String> eventMap() {
        return this.events.get();
    }
}
