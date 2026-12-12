package com.avrix.api.utils;

import com.avrix.api.events.FactionChanges;
import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Capability;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.core.textures.ColorInfo;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.chat.ChatServer;
import zombie.network.packets.INetworkPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Server-side helpers for creating, querying and modifying factions.
 * <p>
 * Mutations must run on the game thread and are unavailable on multiplayer clients.
 * Server changes are broadcast through the vanilla faction synchronization packet.
 * Actor-aware overloads require the {@link Capability#FactionCheat} capability.
 */
public final class FactionUtils {

    private FactionUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns all registered factions.
     *
     * @return immutable faction snapshot
     */
    public static List<Faction> getFactions() {
        ArrayList<Faction> factions = Faction.getFactions();
        return factions == null ? List.of() : List.copyOf(factions);
    }

    /**
     * Finds a faction by name.
     *
     * @param name faction name
     * @return matching faction, or {@code null}
     */
    public static Faction getByName(String name) {
        return name == null || name.isBlank() ? null : Faction.getFaction(name.strip());
    }

    /**
     * Returns the faction of a player, whether they are the owner or a member.
     *
     * @param player target player
     * @return player faction, or {@code null}
     */
    public static Faction getForPlayer(IsoPlayer player) {
        return player == null ? null : getForPlayer(player.getUsername());
    }

    /**
     * Returns the faction of a player by username.
     *
     * @param username target username
     * @return player faction, or {@code null}
     */
    public static Faction getForPlayer(String username) {
        return username == null || username.isBlank() ? null : Faction.getPlayerFaction(username.strip());
    }

    /**
     * Creates a faction and synchronizes it with clients.
     *
     * @param name  faction name
     * @param owner owner username
     * @return created faction, or {@code null} if creation was rejected
     */
    public static Faction create(String name, String owner) {
        return createObserved(null, name, owner);
    }

    private static Faction createObserved(String actor, String name, String owner) {
        String factionName = cleanName(name);
        String ownerName = cleanName(owner);
        if (GameClient.client || factionName == null || ownerName == null
                || factionName.length() < 3 || factionName.length() > 15
                || Faction.factionExist(factionName) || Faction.isAlreadyInFaction(ownerName)) {
            return null;
        }

        Faction faction = new Faction(factionName, ownerName);
        if (!Faction.getFactions().add(faction)) {
            return null;
        }
        FactionChanges.created(faction, actor);
        if (GameServer.server && ChatServer.isInited()) {
            ChatServer.getInstance().createFactionChat(factionName);
        }
        sync(faction);
        return faction;
    }

    /**
     * Creates a faction after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param name  faction name
     * @param owner owner username
     * @return created faction, or {@code null} when the actor is not allowed
     */
    public static Faction create(IsoPlayer actor, String name, String owner) {
        return PermissionsManager.hasCapability(actor, Capability.FactionCheat)
                ? createObserved(actor.getUsername(), name, owner)
                : null;
    }

    /**
     * Adds a player to a faction.
     *
     * @param faction  target faction
     * @param username player username
     * @return {@code true} if the member list changed
     */
    public static boolean addMember(Faction faction, String username) {
        return addMemberObserved(null, faction, username);
    }

    private static boolean addMemberObserved(String actor, Faction faction, String username) {
        String name = cleanName(username);
        if (GameClient.client || name == null || !registered(faction) || Faction.isAlreadyInFaction(name)) {
            return false;
        }
        try (FactionChanges.Operation change = FactionChanges.changing(faction, actor)) {
            faction.addPlayer(name);
            if (!faction.getPlayers().contains(name)) {
                return false;
            }
            sync(faction);
            return true;
        }
    }

    /**
     * Adds a player to a faction after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param faction  target faction
     * @param username player username
     * @return {@code true} if the actor is allowed and the member was added
     */
    public static boolean addMember(IsoPlayer actor, Faction faction, String username) {
        return PermissionsManager.hasCapability(actor, Capability.FactionCheat)
                && addMemberObserved(actor.getUsername(), faction, username);
    }

    /**
     * Removes a player from a faction.
     *
     * @param faction  target faction
     * @param username player username
     * @return {@code true} if the member list changed
     */
    public static boolean removeMember(Faction faction, String username) {
        return removeMemberObserved(null, faction, username);
    }

    private static boolean removeMemberObserved(String actor, Faction faction, String username) {
        String name = cleanName(username);
        if (GameClient.client || name == null || !registered(faction) || Objects.equals(faction.getOwner(), name)
                || !faction.getPlayers().contains(name)) {
            return false;
        }
        try (FactionChanges.Operation change = FactionChanges.changing(faction, actor)) {
            faction.removePlayer(name);
            if (faction.getPlayers().contains(name)) {
                return false;
            }
            sync(faction);
            return true;
        }
    }

    /**
     * Removes a player from a faction after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param faction  target faction
     * @param username player username
     * @return {@code true} if the actor is allowed and the member was removed
     */
    public static boolean removeMember(IsoPlayer actor, Faction faction, String username) {
        return PermissionsManager.hasCapability(actor, Capability.FactionCheat)
                && removeMemberObserved(actor.getUsername(), faction, username);
    }

    /**
     * Checks whether a username is the owner or a member of a faction.
     *
     * @param faction  target faction
     * @param username player username
     * @return {@code true} if the player belongs to the faction
     */
    public static boolean isMember(Faction faction, String username) {
        String name = cleanName(username);
        return faction != null && name != null
                && (Objects.equals(faction.getOwner(), name) || faction.getPlayers().contains(name));
    }

    /**
     * Checks whether two players are members of the same faction.
     *
     * @param first  first player
     * @param second second player
     * @return {@code true} if both players share a faction
     */
    public static boolean areInSameFaction(IsoPlayer first, IsoPlayer second) {
        return second != null && isMember(getForPlayer(first), second.getUsername());
    }

    /**
     * Sets a faction tag and synchronizes it with clients.
     *
     * @param faction target faction
     * @param tag     new tag, or {@code null} to clear it
     * @return {@code true} if the authoritative tag changed
     */
    public static boolean setTag(Faction faction, String tag) {
        String normalized = cleanName(tag);
        if (GameClient.client || !registered(faction) || Objects.equals(faction.getTag(), normalized)) {
            return false;
        }
        try (FactionChanges.Operation change = FactionChanges.changing(faction, null)) {
            faction.setTag(normalized);
            if (!Objects.equals(faction.getTag(), normalized)) {
                return false;
            }
            sync(faction);
            return true;
        }
    }

    /**
     * Synchronizes a faction with connected clients and its chat room.
     *
     * @param faction target faction
     */
    public static void sync(Faction faction) {
        if (GameClient.client || !GameServer.server || !registered(faction)) {
            return;
        }
        if (ChatServer.isInited()) {
            ChatServer.getInstance().syncFactionChatMembers(
                    faction.getName(), faction.getOwner(), faction.getPlayers());
        }
        if (GameServer.udpEngine != null) {
            Faction payload = faction.getTag() == null ? tagRemovalPayload(faction) : faction;
            INetworkPacket.sendToAll(PacketTypes.PacketType.FactionSync, payload);
        }
    }

    static Faction tagRemovalPayload(Faction faction) {
        // Vanilla clients ignore absent tags, but apply an empty tag from the standard packet.
        Faction payload = new Faction();
        payload.setName(faction.getName());
        payload.setOwner(faction.getOwner());
        payload.getPlayers().addAll(faction.getPlayers());
        payload.setTag("");
        ColorInfo color = new ColorInfo();
        if (faction.getTagColor() != null) {
            color.set(faction.getTagColor());
        }
        payload.setTagColor(color);
        return payload;
    }

    private static boolean registered(Faction faction) {
        return faction != null && Faction.getFactions().contains(faction);
    }

    private static String cleanName(String name) {
        return name == null || name.isBlank() ? null : name.strip();
    }
}
