package io.github.brov3r.bettermap.map;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.chat.ChatMessage;
import zombie.characters.IsoPlayer;

/**
 * Per-world coordinator for map context snapshots, shared markers and map actions.
 */
final class WorldContext {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldContext.class);
    private static final long SYMBOLS_REFRESH_INTERVAL_NANOS = 1_000_000_000L;

    private final WorldDetails details = new WorldDetails();
    private final WorldSymbols symbols = new WorldSymbols();
    private final GroupPings pings = new GroupPings();

    private boolean detailsDisabled;
    private boolean vehiclesDisabled;
    private boolean symbolsDisabled;
    private boolean pingsDisabled;
    private boolean adminDisabled;
    private MapReveal reveal = MapReveal.NONE;

    private boolean symbolsCaptured;
    private long symbolsCapturedNanos;
    private List<MapNote> symbolSnapshot = List.of();

    /**
     * Creates a fresh per-world context with all optional sources enabled.
     */
    WorldContext() {
    }

    void sampleVehicles(IsoPlayer player, VehicleMemory memory) {
        if (!vehiclesDisabled) {
            try {
                details.sampleVehicles(player, memory);
            } catch (RuntimeException exception) {
                vehiclesDisabled = true;
                LOGGER.warn("Vehicle observation is unavailable in this world", exception);
            }
        }
    }

    /**
     * Captures an immutable map context snapshot for the current player and viewport.
     *
     * @param player local player whose map view is being captured
     * @param center current map viewport center in world coordinates
     * @param span current viewport diagonal span in world tiles
     * @param fog current world fog snapshot used to validate visible map points
     * @param people current people markers to include in the context
     * @param profile current layer preferences, if available
     * @return immutable map context where failed optional sources contribute empty or disabled values
     */
    MapContext capture(IsoPlayer player, MapScene.Point center, double span, WorldFog fog,
            List<MapScene.Person> people, MapProfile profile) {
        MapDetails mapDetails = mapDetails(player, center, span, fog, profile);

        List<MapNote> notes = List.of();
        boolean factionNotes = false;
        boolean houseNotes = false;
        if (!symbolsDisabled) {
            notes = symbolSnapshot();
            if (!symbolsDisabled) {
                try {
                    factionNotes = symbols.canShare(true);
                    houseNotes = symbols.canShare(false);
                } catch (RuntimeException exception) {
                    notes = List.of();
                    factionNotes = false;
                    houseNotes = false;
                    failSymbols("check note sharing permissions", exception);
                }
            }
        }

        List<MapPing> activePings = List.of();
        boolean factionPing = false;
        boolean housePing = false;
        if (!pingsDisabled) {
            try {
                List<MapPing> active = pings.active();
                activePings = active == null ? List.of() : List.copyOf(active);
                factionPing = pings.available(true);
                housePing = pings.available(false);
            } catch (RuntimeException exception) {
                activePings = List.of();
                factionPing = false;
                housePing = false;
                failPings("read active pings", exception);
            }
        }

        MapCommand permissions = permissions();
        return new MapContext(mapDetails, notes, activePings, permissions, factionPing, housePing,
                factionNotes, houseNotes, people == null ? List.of() : people);
    }

    /**
     * Forwards a chat message to the group ping source for ping updates.
     *
     * @param message received chat message to process
     */
    void receive(ChatMessage message) {
        if (pingsDisabled) {
            return;
        }
        try {
            pings.receive(message);
        } catch (RuntimeException exception) {
            failPings("receive a chat ping message", exception);
        }
    }

    /**
     * Revalidates a map action request against its required fields and the current fog snapshot, then executes it.
     *
     * @param request requested map action containing its point and text
     * @param fog current world fog snapshot used to reject actions on unknown points
     * @return true when the action was accepted and executed, false when invalid, hidden or failed
     */
    boolean execute(MapContext.Request request, WorldFog fog) {
        if (request == null || request.action() == null) {
            return false;
        }
        MapContext.Action action = request.action();
        MapScene.Point point = request.point();
        String text = request.text() == null ? "" : request.text();
        if (!validRequest(action, point, text, fog)) {
            return false;
        }
        try {
            return switch (action) {
                case TELEPORT -> teleport(point);
                case TO_PLAYER -> teleportTo(text, false);
                case BRING -> teleportTo(text, true);
                case ZONES -> zones();
                case REVEAL_MAP -> setReveal(MapReveal.ALL);
                case REVEAL_AREA -> setReveal(new MapReveal(false, point));
                case RESTORE_FOG -> setReveal(MapReveal.NONE);
                case PING_FACTION -> sendPing(point, true);
                case PING_HOUSE -> sendPing(point, false);
                case SHARE_FACTION -> shareNote(text, point, true);
                case SHARE_HOUSE -> shareNote(text, point, false);
                default -> false;
            };
        } catch (RuntimeException exception) {
            failAction(action, exception);
            return false;
        }
    }

    /**
     * Clears all active group pings without affecting other map features.
     */
    void clear() {
        if (pingsDisabled) {
            return;
        }
        try {
            pings.clear();
        } catch (RuntimeException exception) {
            failPings("clear active pings", exception);
        }
    }

    private MapDetails mapDetails(IsoPlayer player, MapScene.Point center, double span, WorldFog fog,
            MapProfile profile) {
        if (detailsDisabled) {
            return MapDetails.empty();
        }
        try {
            MapDetails captured = details.capture(player, center, span, fog, profile);
            return captured == null ? MapDetails.empty() : captured;
        } catch (RuntimeException exception) {
            failDetails("capture map details", exception);
            return MapDetails.empty();
        }
    }

    private List<MapNote> symbolSnapshot() {
        if (symbolsDisabled) {
            return List.of();
        }
        long now = System.nanoTime();
        if (symbolsCaptured && now - symbolsCapturedNanos < SYMBOLS_REFRESH_INTERVAL_NANOS) {
            return symbolSnapshot;
        }
        symbolsCapturedNanos = now;
        try {
            List<MapNote> snapshot = symbols.snapshot();
            symbolSnapshot = snapshot == null ? List.of() : List.copyOf(snapshot);
            symbolsCaptured = true;
            return symbolSnapshot;
        } catch (RuntimeException exception) {
            failSymbols("refresh the shared note snapshot", exception);
            return List.of();
        }
    }

    private MapCommand permissions() {
        if (adminDisabled) {
            return MapCommand.none();
        }
        try {
            MapCommand permissions = WorldAdmin.permissions();
            return permissions == null ? MapCommand.none() : permissions;
        } catch (RuntimeException exception) {
            failAdmin("read administrator permissions", exception);
            return MapCommand.none();
        }
    }

    private static boolean validRequest(MapContext.Action action, MapScene.Point point, String text,
            WorldFog fog) {
        return switch (action) {
            case ZONES, REVEAL_MAP, RESTORE_FOG -> true;
            case REVEAL_AREA -> validPoint(point) && fog != null && fog.contains(point);
            case TELEPORT -> validPoint(point);
            case TO_PLAYER, BRING, SHARE_FACTION, SHARE_HOUSE ->
                    validPoint(point) && known(fog, point) && !text.isBlank();
            case PING_FACTION, PING_HOUSE -> validPoint(point) && known(fog, point);
            default -> false;
        };
    }

    private static boolean validPoint(MapScene.Point point) {
        return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y());
    }

    private static boolean known(WorldFog fog, MapScene.Point point) {
        return fog != null && fog.known(point);
    }

    private boolean setReveal(MapReveal requested) {
        if (!permissions().reveal()) {
            reveal = MapReveal.NONE;
            return false;
        }
        reveal = requested;
        return true;
    }

    MapReveal reveal() {
        if (reveal != MapReveal.NONE) {
            reveal = reveal.authorized(permissions());
        }
        return reveal;
    }

    void resetReveal() {
        reveal = MapReveal.NONE;
    }

    private boolean teleport(MapScene.Point point) {
        if (adminDisabled) {
            return false;
        }
        return WorldAdmin.teleport(point);
    }

    private boolean teleportTo(String username, boolean bring) {
        if (adminDisabled) {
            return false;
        }
        return WorldAdmin.teleportTo(username, bring);
    }

    private boolean zones() {
        if (adminDisabled) {
            return false;
        }
        return WorldAdmin.zones();
    }

    private boolean sendPing(MapScene.Point point, boolean faction) {
        if (pingsDisabled) {
            return false;
        }
        return pings.send(point, faction);
    }

    private boolean shareNote(String text, MapScene.Point point, boolean faction) {
        if (symbolsDisabled) {
            return false;
        }
        return symbols.share(text, point, faction);
    }

    private void failDetails(String stage, RuntimeException exception) {
        detailsDisabled = true;
        LOGGER.error("BetterMap map details source failed while trying to {}; disabling it until the next world",
                stage, exception);
    }

    private void failSymbols(String stage, RuntimeException exception) {
        symbolsDisabled = true;
        symbolSnapshot = List.of();
        LOGGER.error("BetterMap shared notes source failed while trying to {}; disabling it until the next world",
                stage, exception);
    }

    private void failPings(String stage, RuntimeException exception) {
        pingsDisabled = true;
        LOGGER.error("BetterMap group pings source failed while trying to {}; disabling it until the next world",
                stage, exception);
    }

    private void failAdmin(String stage, RuntimeException exception) {
        adminDisabled = true;
        LOGGER.error("BetterMap map actions source failed while trying to {}; disabling it until the next world",
                stage, exception);
    }

    private void failAction(MapContext.Action action, RuntimeException exception) {
        LOGGER.error("BetterMap action {} failed; disabling its source until the next world", action, exception);
        switch (action) {
            case TELEPORT, TO_PLAYER, BRING, ZONES, REVEAL_MAP, REVEAL_AREA, RESTORE_FOG -> adminDisabled = true;
            case PING_FACTION, PING_HOUSE -> pingsDisabled = true;
            case SHARE_FACTION, SHARE_HOUSE -> {
                symbolsDisabled = true;
                symbolSnapshot = List.of();
            }
            default -> {
                // Unknown actions cannot be delegated to a source.
            }
        }
    }
}
