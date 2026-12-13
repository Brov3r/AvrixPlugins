package io.github.brov3r.survivex.vehicle;

import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.api.utils.SafehouseUtils;
import com.avrix.api.utils.TeleportUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.areas.SafeHouse;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.packets.INetworkPacket;
import zombie.vehicles.BaseVehicle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Ejects connected players from a vehicle before the vehicle is removed.
 * <p>
 * All living connected players are checked and assigned a distinct safe landing tile before any
 * exit or teleport is performed. A failed check cancels the whole operation, so the caller can
 * keep the vehicle when {@link #eject(BaseVehicle)} returns {@code -1}.
 */
final class VehiclePassengers {

    private static final Logger LOGGER = LoggerFactory.getLogger(VehiclePassengers.class);

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private VehiclePassengers() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Ejects every living connected player from the vehicle.
     * <p>
     * Passengers are exited through the normal server exit flow: the seat is captured, the
     * vehicle exit is applied, driver authorization is revoked and a {@code VehicleExit} packet is
     * broadcast before the player is teleported to a preassigned square.
     *
     * @param vehicle vehicle whose passengers are ejected
     * @return ejected player count, {@code 0} when no living player is seated, or {@code -1} when
     *         the vehicle cannot be unloaded without losing a passenger
     */
    static int eject(BaseVehicle vehicle) {
        if (vehicle == null) {
            return -1;
        }
        try {
            if (!vehicle.hasPassenger()) {
                return 0;
            }
            List<IsoPlayer> players = passengers(vehicle);
            if (players == null) {
                return -1;
            }
            if (players.isEmpty()) {
                return 0;
            }
            List<IsoGridSquare> assigned = assign(players, VehicleLanding.nearby(vehicle));
            if (assigned == null) {
                return -1;
            }
            for (int i = 0; i < players.size(); i++) {
                if (!leave(players.get(i), vehicle, assigned.get(i))) {
                    return -1;
                }
            }
            return players.size();
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not eject players from vehicle {}", vehicle.getSqlId(), exception);
            return -1;
        }
    }

    /**
     * Collects living connected players seated in the vehicle.
     * <p>
     * An empty seat is skipped. Any occupied seat that is not a supported living player, a
     * player seated in another vehicle or a duplicated player rejects the whole operation.
     *
     * @param vehicle vehicle whose seats are checked
     * @return players ready to be ejected, or {@code null} when an occupied seat is unsupported
     */
    private static List<IsoPlayer> passengers(BaseVehicle vehicle) {
        Set<IsoPlayer> unique = Collections.newSetFromMap(new IdentityHashMap<>());
        List<IsoPlayer> players = new ArrayList<>();
        for (int seat = 0; seat < vehicle.getMaxPassengers(); seat++) {
            IsoGameCharacter character = vehicle.getCharacter(seat);
            if (character == null) {
                continue;
            }
            if (!(character instanceof IsoPlayer player)) {
                return null;
            }
            if (player.isAnimal() || player.isDead() || player.getVehicle() != vehicle
                    || !unique.add(player)) {
                return null;
            }
            if (!canTeleport(player)) {
                return null;
            }
            players.add(player);
        }
        return players;
    }

    /**
     * Checks the network and character preconditions required by the teleport utilities.
     *
     * @param player player to check
     * @return {@code true} if the player is fully connected and in a teleportable state
     */
    private static boolean canTeleport(IsoPlayer player) {
        boolean connected = PlayerLookupUtils.getConnection(player)
                .filter(connection -> connection.isFullyConnected()
                        && connection.hasPlayer(player)
                        && !GameServer.isDelayedDisconnect(connection))
                .isPresent();
        return connected
                && player.getNetworkCharacterAI() != null
                && !player.isClimbing()
                && !player.isFalling()
                && !player.isRagdoll()
                && !player.isGrappling()
                && !player.isBeingGrappled()
                && !player.hasAttachedAnimals();
    }

    /**
     * Finds a complete landing assignment using augmenting paths.
     * <p>
     * Landings are tried in breadth-first order, so a free near square is preferred. When a later
     * player has no free edge, an earlier player is moved to another square instead of failing.
     *
     * @param players  players to eject
     * @param landings safe squares around the vehicle in distance order
     * @return one landing per player, or {@code null} when no complete assignment exists
     */
    private static List<IsoGridSquare> assign(List<IsoPlayer> players, List<IsoGridSquare> landings) {
        int[] matched = new int[landings.size()];
        Arrays.fill(matched, -1);
        for (int player = 0; player < players.size(); player++) {
            if (!augment(player, players, landings, matched, new boolean[landings.size()])) {
                return null;
            }
        }
        List<IsoGridSquare> assigned = new ArrayList<>(Collections.nCopies(players.size(), null));
        for (int landing = 0; landing < matched.length; landing++) {
            if (matched[landing] >= 0) {
                assigned.set(matched[landing], landings.get(landing));
            }
        }
        return assigned;
    }

    /**
     * Tries to find an augmenting path for one player.
     *
     * @param player   index of the player to match
     * @param players  all players to eject
     * @param landings safe squares in distance order
     * @param matched  player index matched to each landing, or {@code -1}
     * @param visited  landings already reached by this attempt
     * @return {@code true} if the player and every displaced player were reassigned
     */
    private static boolean augment(int player, List<IsoPlayer> players, List<IsoGridSquare> landings,
                                   int[] matched, boolean[] visited) {
        for (int index = 0; index < landings.size(); index++) {
            if (visited[index]) {
                continue;
            }
            IsoPlayer candidate = players.get(player);
            IsoGridSquare landing = landings.get(index);
            if (!landing.isFree(true) || !accessible(candidate, landing)) {
                continue;
            }
            visited[index] = true;
            if (matched[index] < 0
                    || augment(matched[index], players, landings, matched, visited)) {
                matched[index] = player;
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether the player may enter the safehouse containing the square.
     *
     * @param player player to move
     * @param square candidate square
     * @return {@code true} if the square is outside safehouses or the player is allowed inside
     */
    private static boolean accessible(IsoPlayer player, IsoGridSquare square) {
        SafeHouse safehouse = SafehouseUtils.getAt(square);
        return safehouse == null || SafehouseUtils.isAllowed(safehouse, player);
    }

    /**
     * Exits one player through the server exit flow and teleports them to the assigned square.
     *
     * @param player  player to move
     * @param vehicle vehicle the player is seated in
     * @param landing square assigned to the player
     * @return {@code true} if the player left the vehicle and reached the landing square
     */
    private static boolean leave(IsoPlayer player, BaseVehicle vehicle, IsoGridSquare landing) {
        int seat = vehicle.getSeat(player);
        if (seat < 0 || !vehicle.exit(player)) {
            return false;
        }
        if (seat == 0) {
            vehicle.authorizationServerOnSeat(player, false);
        }
        INetworkPacket.sendToAll(PacketTypes.PacketType.VehicleExit, vehicle, player, seat);
        if (player.getVehicle() != null) {
            return false;
        }
        wakeUp(player);
        return TeleportUtils.teleportPlayer(player, landing);
    }

    /**
     * Wakes a sleeping player through the normal server flow before the teleport.
     *
     * @param player player that must be awake for the teleport utilities
     */
    private static void wakeUp(IsoPlayer player) {
        if (!player.isAsleep()) {
            return;
        }
        player.setAsleep(false);
        player.setAsleepTime(0.0f);
        INetworkPacket.sendToAll(PacketTypes.PacketType.WakeUpPlayer, player);
    }
}
