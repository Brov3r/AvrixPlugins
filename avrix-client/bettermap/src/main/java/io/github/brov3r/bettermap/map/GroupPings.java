package io.github.brov3r.bettermap.map;

import com.avrix.api.utils.FactionUtils;
import com.avrix.api.utils.SafehouseUtils;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatBase;
import zombie.chat.ChatManager;
import zombie.chat.ChatMessage;
import zombie.chat.ChatUtility;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.iso.areas.SafeHouse;
import zombie.network.ServerOptions;
import zombie.network.chat.ChatType;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Group map pings exchanged through vanilla faction and safehouse chat for one world.
 * <p>
 * All methods must be called on the game thread.
 */
final class GroupPings {
    private static final int CELL_SIZE = 256;
    private static final long LOCAL_COOLDOWN_NANOS = 1_000_000_000L;

    private final MapPing.Cache pings = new MapPing.Cache();
    private boolean sent;
    private long lastSendNanos;

    /**
     * Creates an empty ping controller for one world.
     */
    GroupPings() {
    }

    /**
     * Reports whether the requested group chat channel can currently send a ping.
     *
     * @param faction whether to use faction chat instead of safehouse chat
     * @return {@code true} when the client is connected, chat is working and the local player belongs to the group
     */
    boolean available(boolean faction) {
        if (!WorldPlayers.connectedClient()) {
            return false;
        }
        ChatManager manager = ChatManager.getInstance();
        if (!manager.isWorking()) {
            return false;
        }
        ChatType type = chatType(faction);
        if (!ChatUtility.chatStreamEnabled(type) || !Boolean.TRUE.equals(manager.isPlayerCanUseChat(type))) {
            return false;
        }
        IsoPlayer local = localPlayer();
        if (local == null) {
            return false;
        }
        String username = local.getUsername();
        return username != null && !username.isBlank() && sameGroup(local, username, faction);
    }

    /**
     * Sends a map ping through the selected group chat without adding a local echo.
     *
     * @param point map location in world tile coordinates
     * @param faction whether to send to faction chat instead of safehouse chat
     * @return {@code true} when the payload was submitted to chat
     */
    boolean send(MapScene.Point point, boolean faction) {
        if (point == null || !available(faction)) {
            return false;
        }
        int x = tileCoordinate(point.x());
        int y = tileCoordinate(point.y());
        if (x < 0 || y < 0 || !insideWorldBounds(x, y)) {
            return false;
        }
        String payload = MapPing.encode(randomId(), x, y);
        ServerOptions options = ServerOptions.instance;
        if (payload.length() > options.chatMessageCharacterLimit.getValue()) {
            return false;
        }
        long now = System.nanoTime();
        if (sent && now - lastSendNanos < cooldownNanos(options)) {
            return false;
        }
        ChatManager.getInstance().sendMessageToChat(chatType(faction), payload);
        sent = true;
        lastSendNanos = now;
        return true;
    }

    /**
     * Accepts a ping from a faction or safehouse chat message after validating the author and group.
     *
     * @param message chat message delivered by the game
     */
    void receive(ChatMessage message) {
        if (!WorldPlayers.connectedClient() || message == null) {
            return;
        }
        ChatBase chat = message.getChat();
        if (chat == null) {
            return;
        }
        ChatType type = chat.getType();
        boolean faction;
        if (type == ChatType.faction) {
            faction = true;
        } else if (type == ChatType.safehouse) {
            faction = false;
        } else {
            return;
        }
        String author = message.getAuthor();
        if (author == null || author.isBlank()) {
            return;
        }
        String cleanAuthor = author.strip();
        IsoPlayer local = localPlayer();
        if (!sameGroup(local, cleanAuthor, faction)) {
            return;
        }
        MapPing.Parsed parsed = MapPing.parse(message.getText());
        if (parsed == null || !insideWorldBounds(parsed.x(), parsed.y())) {
            return;
        }
        long now = System.nanoTime();
        pings.add(cleanAuthor, parsed.id(), new MapScene.Point(parsed.x(), parsed.y()), now, faction);
    }

    /**
     * Returns active pings whose author still shares the current local group.
     *
     * @return immutable list of active pings
     */
    List<MapPing> active() {
        IsoPlayer local = localPlayer();
        long now = System.nanoTime();
        return pings.active(now, entry -> sameGroup(local, entry.ping().author(), entry.faction()));
    }

    /**
     * Clears cached pings and resets the local send cooldown.
     */
    void clear() {
        pings.clear();
        sent = false;
        lastSendNanos = 0L;
    }

    private static ChatType chatType(boolean faction) {
        return faction ? ChatType.faction : ChatType.safehouse;
    }

    private static boolean sameGroup(IsoPlayer local, String author, boolean faction) {
        if (local == null || author == null || author.isBlank()) {
            return false;
        }
        String localName = local.getUsername();
        if (localName == null || localName.isBlank()) {
            return false;
        }
        if (faction) {
            Faction group = FactionUtils.getForPlayer(local);
            return group != null && FactionUtils.isMember(group, localName)
                    && FactionUtils.isMember(group, author);
        }
        SafeHouse safehouse = SafehouseUtils.getForPlayer(local);
        return safehouse != null && SafehouseUtils.isMember(safehouse, localName)
                && SafehouseUtils.isMember(safehouse, author);
    }

    private static IsoPlayer localPlayer() {
        IsoPlayer[] players = IsoPlayer.players;
        if (players != null && players.length > 0 && players[0] != null) {
            return players[0];
        }
        return IsoPlayer.getInstance();
    }

    private static int tileCoordinate(double value) {
        if (!Double.isFinite(value)) {
            return -1;
        }
        double floored = Math.floor(value);
        if (floored < 0.0 || floored > Integer.MAX_VALUE) {
            return -1;
        }
        return (int) floored;
    }

    private static long cooldownNanos(ServerOptions options) {
        int seconds = Math.max(0, options.chatMessageSlowModeTime.getValue());
        return Math.max(LOCAL_COOLDOWN_NANOS, TimeUnit.SECONDS.toNanos(seconds));
    }

    private static String randomId() {
        return String.format(Locale.ROOT, "%08x", ThreadLocalRandom.current().nextInt());
    }

    private static boolean insideWorldBounds(int x, int y) {
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return false;
        }
        IsoMetaGrid grid = world.getMetaGrid();
        if (grid == null) {
            return false;
        }
        int minCellX = grid.getMinX();
        int minCellY = grid.getMinY();
        int maxCellX = grid.getMaxX();
        int maxCellY = grid.getMaxY();
        if (minCellX > maxCellX || minCellY > maxCellY) {
            return false;
        }
        long minX = (long) minCellX * CELL_SIZE;
        long minY = (long) minCellY * CELL_SIZE;
        long maxX = ((long) maxCellX + 1L) * CELL_SIZE;
        long maxY = ((long) maxCellY + 1L) * CELL_SIZE;
        return x >= minX && x < maxX && y >= minY && y < maxY;
    }
}
