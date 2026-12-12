package com.avrix.api.utils;

import com.avrix.api.events.SafehouseChanges;
import com.avrix.api.mixins.server.SafehouseChatAccessor;
import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.iso.BuildingDef;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.SafeHouse;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.ServerOptions;
import zombie.network.chat.ChatServer;
import zombie.network.packets.INetworkPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Server-side helpers for creating, querying and modifying safehouses.
 * <p>
 * Mutations must run on the game thread and are unavailable on multiplayer clients.
 * Server changes are synchronized through the vanilla safehouse packets.
 * Actor-aware overloads require the {@link Capability#CanSetupSafehouses} capability.
 */
public final class SafehouseUtils {

    private SafehouseUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns all registered safehouses.
     *
     * @return immutable safehouse snapshot
     */
    public static List<SafeHouse> getSafehouses() {
        ArrayList<SafeHouse> safehouses = SafeHouse.getSafehouseList();
        return safehouses == null ? List.of() : List.copyOf(safehouses);
    }

    /**
     * Finds a safehouse owned by the given username.
     *
     * @param username owner username
     * @return matching safehouse, or {@code null}
     */
    public static SafeHouse getByOwner(String username) {
        return username == null || username.isBlank() ? null : SafeHouse.getSafehouseByOwner(username.strip());
    }

    /**
     * Finds a safehouse by its title.
     *
     * @param title safehouse title
     * @return matching safehouse, or {@code null}
     */
    public static SafeHouse getByTitle(String title) {
        return title == null || title.isBlank() ? null : SafeHouse.getSafeHouse(title.strip());
    }

    /**
     * Finds the safehouse containing a grid square.
     *
     * @param square target square
     * @return safehouse, or {@code null}
     */
    public static SafeHouse getAt(IsoGridSquare square) {
        return square == null ? null : SafeHouse.getSafeHouse(square);
    }

    /**
     * Finds the safehouse containing a world position.
     *
     * @param x world X
     * @param y world Y
     * @return safehouse, or {@code null}
     */
    public static SafeHouse getAt(float x, float y) {
        for (SafeHouse safehouse : getSafehouses()) {
            if (safehouse.containsLocation(x, y)) {
                return safehouse;
            }
        }
        return null;
    }

    /**
     * Returns the safehouse of a player, whether they are the owner or a member.
     *
     * @param player target player
     * @return safehouse, or {@code null}
     */
    public static SafeHouse getForPlayer(IsoPlayer player) {
        String username = player == null ? null : cleanName(player.getUsername());
        return username == null ? null : SafeHouse.hasSafehouse(username);
    }

    /**
     * Creates an administrative rectangle without applying the player claim rules.
     *
     * @param owner owner player
     * @param x     safehouse X
     * @param y     safehouse Y
     * @param w     safehouse width
     * @param h     safehouse height
     * @param title display title
     * @return created safehouse, or {@code null} when creation failed
     */
    public static SafeHouse create(IsoPlayer owner, int x, int y, int w, int h, String title) {
        return createAdministrative(null, owner, x, y, w, h, title);
    }

    private static SafeHouse createAdministrative(String actor, IsoPlayer owner, int x, int y, int w, int h,
                                                 String title) {
        String username = owner == null ? null : cleanName(owner.getUsername());
        if (GameClient.client || username == null || !validBounds(x, y, w, h)
                || conflicts(x, y, x + w, y + h)) {
            return null;
        }

        try (SafehouseChanges.Operation change = SafehouseChanges.creating(actor)) {
            SafeHouse safehouse = SafeHouse.addSafeHouse(x, y, w, h, username);
            if (!registered(safehouse)) {
                return null;
            }
            if (change != null) {
                change.trackCreated(safehouse);
            }
            if (title != null && !title.isBlank()) {
                safehouse.setTitle(title.strip());
            }
            sync(safehouse);
            return safehouse;
        }
    }

    /**
     * Creates an administrative rectangle after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param owner owner player
     * @param x     safehouse X
     * @param y     safehouse Y
     * @param w     safehouse width
     * @param h     safehouse height
     * @param title display title
     * @return created safehouse, or {@code null} when the actor is not allowed
     */
    public static SafeHouse create(IsoPlayer actor, IsoPlayer owner, int x, int y, int w, int h, String title) {
        return PermissionsManager.hasCapability(actor, Capability.CanSetupSafehouses)
                ? createAdministrative(actor.getUsername(), owner, x, y, w, h, title)
                : null;
    }

    /**
     * Removes a safehouse.
     *
     * @param safehouse target safehouse
     * @return {@code true} if the safehouse was removed
     */
    public static boolean remove(SafeHouse safehouse) {
        return removeObserved(null, safehouse);
    }

    private static boolean removeObserved(String actor, SafeHouse safehouse) {
        if (GameClient.client || !registered(safehouse)) {
            return false;
        }
        try (SafehouseChanges.Operation change = SafehouseChanges.changing(safehouse, actor)) {
            SafeHouse.removeSafeHouse(safehouse);
            if (registered(safehouse)) {
                return false;
            }
            if (GameServer.server && GameServer.udpEngine != null) {
                INetworkPacket.sendToAll(PacketTypes.PacketType.SafehouseRelease, safehouse);
            }
            String chatId = safehouse.getId();
            if (GameServer.server && ChatServer.isInited() && chatId != null
                    && SafehouseChatAccessor.avrix$getSafehouseChats().containsKey(chatId)) {
                ChatServer.getInstance().removeSafehouseChat(chatId);
            }
            return true;
        }
    }

    /**
     * Removes a safehouse after checking the actor's capability.
     *
     * @param actor     player performing the action
     * @param safehouse target safehouse
     * @return {@code true} if the actor is allowed and the safehouse was removed
     */
    public static boolean remove(IsoPlayer actor, SafeHouse safehouse) {
        return PermissionsManager.hasCapability(actor, Capability.CanSetupSafehouses)
                && removeObserved(actor.getUsername(), safehouse);
    }

    /**
     * Adds a player to a safehouse.
     *
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the member list changed
     */
    public static boolean addMember(SafeHouse safehouse, String username) {
        return addMemberObserved(null, safehouse, username);
    }

    private static boolean addMemberObserved(String actor, SafeHouse safehouse, String username) {
        String name = cleanName(username);
        if (GameClient.client || name == null || !registered(safehouse) || isMember(safehouse, name)) {
            return false;
        }
        try (SafehouseChanges.Operation change = SafehouseChanges.changing(safehouse, actor)) {
            safehouse.addPlayer(name);
            if (!safehouse.getPlayers().contains(name)) {
                return false;
            }
            sync(safehouse);
            return true;
        }
    }

    /**
     * Adds a player to a safehouse after checking the actor's capability.
     *
     * @param actor     player performing the action
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the actor is allowed and the member was added
     */
    public static boolean addMember(IsoPlayer actor, SafeHouse safehouse, String username) {
        return PermissionsManager.hasCapability(actor, Capability.CanSetupSafehouses)
                && addMemberObserved(actor.getUsername(), safehouse, username);
    }

    /**
     * Removes a player from a safehouse without moving them out.
     *
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the member list changed
     */
    public static boolean removeMember(SafeHouse safehouse, String username) {
        return removeMemberObserved(null, safehouse, username, false);
    }

    private static boolean removeMemberObserved(String actor, SafeHouse safehouse, String username, boolean kick) {
        String name = cleanName(username);
        if (GameClient.client || name == null || !registered(safehouse) || Objects.equals(safehouse.getOwner(), name)
                || !safehouse.getPlayers().contains(name)) {
            return false;
        }
        try (SafehouseChanges.Operation change = SafehouseChanges.changing(safehouse, actor)) {
            boolean nativeKick = kick && GameServer.server && GameServer.udpEngine != null;
            if (nativeKick) {
                SafeHouse.kickUserFromSafehouse(safehouse, name);
            } else {
                safehouse.removePlayer(name);
            }
            if (safehouse.getPlayers().contains(name)) {
                return false;
            }
            safehouse.updatePlayersConnected();
            if (nativeKick) {
                syncChat(safehouse);
            } else {
                sync(safehouse);
            }
            return true;
        }
    }

    /**
     * Removes a player from a safehouse after checking the actor's capability.
     *
     * @param actor     player performing the action
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the actor is allowed and the member was removed
     */
    public static boolean removeMember(IsoPlayer actor, SafeHouse safehouse, String username) {
        return PermissionsManager.hasCapability(actor, Capability.CanSetupSafehouses)
                && removeMemberObserved(actor.getUsername(), safehouse, username, false);
    }

    /**
     * Kicks a player from a safehouse and teleports them outside when necessary.
     *
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the player was kicked
     */
    public static boolean kickMember(SafeHouse safehouse, String username) {
        return removeMemberObserved(null, safehouse, username, true);
    }

    /**
     * Kicks a player from a safehouse after checking the actor's capability.
     *
     * @param actor     player performing the action
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the actor is allowed and the player was kicked
     */
    public static boolean kickMember(IsoPlayer actor, SafeHouse safehouse, String username) {
        return PermissionsManager.hasCapability(actor, Capability.CanSetupSafehouses)
                && removeMemberObserved(actor.getUsername(), safehouse, username, true);
    }

    /**
     * Checks whether a username is the owner or a member of a safehouse.
     *
     * @param safehouse target safehouse
     * @param username  player username
     * @return {@code true} if the player belongs to the safehouse
     */
    public static boolean isMember(SafeHouse safehouse, String username) {
        String name = cleanName(username);
        return safehouse != null && name != null
                && (Objects.equals(safehouse.getOwner(), name) || safehouse.getPlayers().contains(name));
    }

    /**
     * Checks whether a player is allowed to enter and use a safehouse.
     *
     * @param safehouse target safehouse
     * @param player    target player
     * @return {@code true} if the player is allowed
     */
    public static boolean isAllowed(SafeHouse safehouse, IsoPlayer player) {
        return safehouse != null && player != null
                && (isMember(safehouse, player.getUsername())
                || Role.hasCapability(player, Capability.CanGoInsideSafehouses));
    }

    /**
     * Checks whether a player meets the vanilla requirements to claim a safehouse.
     *
     * @param player target player
     * @return {@code true} if the player can claim a safehouse
     */
    public static boolean canClaim(IsoPlayer player) {
        if (player == null || cleanName(player.getUsername()) == null || (!GameClient.client && !GameServer.server)) {
            return false;
        }
        ServerOptions options = ServerOptions.getInstance();
        if (options.adminSafehouse.getValue()) {
            return Role.hasCapability(player, Capability.CanSetupSafehouses);
        }
        int days = options.safehouseDaySurvivedToClaim.getValue();
        return options.playerSafehouse.getValue() && getForPlayer(player) == null
                && (days <= 0 || player.getHoursSurvived() >= days * 24L);
    }

    /**
     * Returns the reason why a square cannot be claimed as a safehouse.
     *
     * @param square target square
     * @param player claiming player
     * @return rejection reason, or an empty string when the square can be claimed
     */
    public static String getClaimRejection(IsoGridSquare square, IsoPlayer player) {
        if (square == null || player == null || cleanName(player.getUsername()) == null) {
            return "Invalid safehouse claim";
        }
        if (!GameClient.client && !GameServer.server) {
            return "Safehouse claims are only available in multiplayer";
        }
        ServerOptions options = ServerOptions.getInstance();
        if (!options.playerSafehouse.getValue()
                && (!options.adminSafehouse.getValue() || !Role.hasCapability(player, Capability.CanSetupSafehouses))) {
            return "Safehouse claims are not enabled for this player";
        }
        IsoBuilding building = square.isOutside() ? null : square.getBuilding();
        BuildingDef definition = building == null ? null : building.getDef();
        if (definition == null) {
            return "A safehouse must be claimed inside a building";
        }
        int buildingX = definition.getX();
        int buildingY = definition.getY();
        long x = buildingX - 2L;
        long y = buildingY - 2L;
        long endX = definition.getX2() + 2L;
        long endY = definition.getY2() + 2L;
        if (endX <= buildingX + 2L || endY <= buildingY + 2L || !validBounds(x, y, endX - x, endY - y)) {
            return "Invalid safehouse bounds";
        }
        if (conflicts((int) x, (int) y, (int) endX, (int) endY)) {
            return "The building overlaps an existing safehouse";
        }
        if (IsoWorld.instance == null || IsoWorld.instance.getCell() == null
                || (GameClient.client && (GameClient.instance == null
                || GameClient.instance.getServerSpawnRegions() == null))) {
            return "Safehouse claim data is not available";
        }
        String rejection = SafeHouse.canBeSafehouse(square, player);
        return rejection == null ? "Safehouse claims are not enabled for this player" : rejection;
    }

    /**
     * Synchronizes a safehouse with connected clients and its chat room.
     *
     * @param safehouse target safehouse
     */
    public static void sync(SafeHouse safehouse) {
        if (GameClient.client || !registered(safehouse)) {
            return;
        }
        syncChat(safehouse);
        if (GameServer.server && GameServer.udpEngine != null) {
            INetworkPacket.sendToAll(PacketTypes.PacketType.SafehouseSync, safehouse);
        }
    }

    private static boolean registered(SafeHouse house) {
        return house != null && SafeHouse.getSafehouseList().contains(house);
    }

    private static String cleanName(String name) {
        return name == null || name.isBlank() ? null : name.strip();
    }

    private static boolean validBounds(long x, long y, long width, long height) {
        return x >= Integer.MIN_VALUE && y >= Integer.MIN_VALUE && width > 0 && height > 0
                && width <= Integer.MAX_VALUE && height <= Integer.MAX_VALUE
                && x + width <= Integer.MAX_VALUE && y + height <= Integer.MAX_VALUE
                && SafeHouse.getOnlineID((int) x, (int) y) != -1;
    }

    private static boolean conflicts(int x, int y, int endX, int endY) {
        return SafeHouse.getSafeHouse(SafeHouse.getOnlineID(x, y)) != null
                || SafeHouse.getSafehouseOverlapping(x, y, endX, endY) != null;
    }

    /**
     * Synchronizes safehouse chat members.
     *
     * @param safehouse target safehouse
     */
    private static void syncChat(SafeHouse safehouse) {
        String chatId = safehouse.getId();
        if (!GameServer.server || !ChatServer.isInited() || chatId == null) {
            return;
        }
        ChatServer chat = ChatServer.getInstance();
        if (!SafehouseChatAccessor.avrix$getSafehouseChats().containsKey(chatId)) {
            chat.createSafehouseChat(chatId);
        }
        chat.syncSafehouseChatMembers(chatId, safehouse.getOwner(), safehouse.getPlayers());
    }
}
