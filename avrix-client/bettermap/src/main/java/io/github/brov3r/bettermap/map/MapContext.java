package io.github.brov3r.bettermap.map;

import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of the map content, shared markers and available actions for a map view.
 *
 * @param details map geometry and settlement details for the captured viewport
 * @param notes town and shared map notes displayed on the map
 * @param pings active group pings displayed on the map
 * @param permissions administrator map actions currently permitted to the local player
 * @param factionPing whether faction pings can currently be sent
 * @param housePing whether safehouse pings can currently be sent
 * @param factionNotes whether notes can currently be shared with the faction
 * @param houseNotes whether notes can currently be shared with the safehouse
 * @param people local and visible remote player markers
 */
record MapContext(MapDetails details, List<MapNote> notes, List<MapPing> pings, MapCommand permissions,
        boolean factionPing, boolean housePing, boolean factionNotes, boolean houseNotes,
        List<MapScene.Person> people) {
    private static final double PERSON_HIT_RADIUS_PIXELS = 14.0;
    private static final String PREVIEW_TOWN_NAME = "Demo town";
    private static final double PREVIEW_TOWN_X = 10410.0;
    private static final double PREVIEW_TOWN_Y = 9885.0;
    private static final String PREVIEW_SHARED_NAME = "Demo shared note";
    private static final double PREVIEW_SHARED_X = 10700.0;
    private static final double PREVIEW_SHARED_Y = 9750.0;

    MapContext {
        Objects.requireNonNull(details, "details");
        notes = List.copyOf(notes);
        pings = List.copyOf(pings);
        Objects.requireNonNull(permissions, "permissions");
        people = List.copyOf(people);
    }

    /**
     * Creates a context with no map details, notes, pings, people or available actions.
     *
     * @return immutable empty map context
     */
    static MapContext empty() {
        return new MapContext(MapDetails.empty(), List.of(), List.of(), MapCommand.none(),
                false, false, false, false, List.of());
    }

    /**
     * Creates a self-contained preview context for the demo town without accessing live game state.
     *
     * @param people preview people markers to display on the demo map
     * @return immutable preview context with a town note, a shared demo note and all actions available
     */
    static MapContext preview(List<MapScene.Person> people) {
        return new MapContext(MapDetails.preview(),
                List.of(
                        new MapNote(PREVIEW_TOWN_NAME,
                                new MapScene.Point(PREVIEW_TOWN_X, PREVIEW_TOWN_Y), true, false),
                        new MapNote(PREVIEW_SHARED_NAME,
                                new MapScene.Point(PREVIEW_SHARED_X, PREVIEW_SHARED_Y), false, true)),
                List.of(), new MapCommand(true, true, true, true, true),
                true, true, true, true,
                people == null ? List.of() : people);
    }

    /**
     * Finds the nearest non-local person marker within 14 screen pixels of a map point.
     *
     * @param point click position in map coordinates
     * @param scale map camera scale in pixels per world unit
     * @return nearest non-local person within the hit radius, or null when none is close enough
     */
    MapScene.Person nearest(MapScene.Point point, double scale) {
        if (point == null || !Double.isFinite(scale) || scale <= 0.0) {
            return null;
        }
        MapScene.Person nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        for (MapScene.Person person : people) {
            if (person == null || person.local() || person.point() == null) {
                continue;
            }
            double distance = distanceInPixels(point, person.point(), scale);
            if (distance <= PERSON_HIT_RADIUS_PIXELS && distance < nearestDistance) {
                nearest = person;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    /**
     * Reports whether an action is currently available according to this context.
     *
     * @param action action to check
     * @return true when the action can be offered to the player, false for unavailable or null actions
     */
    boolean allowed(Action action) {
        if (action == null) {
            return false;
        }
        return switch (action) {
            case TELEPORT -> permissions.coordinates();
            case TO_PLAYER -> permissions.toPlayer();
            case BRING -> permissions.bringPlayer();
            case ZONES -> permissions.zones();
            case REVEAL_MAP, REVEAL_AREA, RESTORE_FOG -> permissions.reveal();
            case PING_FACTION -> factionPing;
            case PING_HOUSE -> housePing;
            case SHARE_FACTION -> factionNotes;
            case SHARE_HOUSE -> houseNotes;
            default -> false;
        };
    }

    private static double distanceInPixels(MapScene.Point first, MapScene.Point second, double scale) {
        return Math.hypot(first.x() - second.x(), first.y() - second.y()) * scale;
    }

    /**
     * Map actions that can be requested from the map interface.
     */
    enum Action {
        /**
         * Teleport the local player to the requested map coordinates.
         */
        TELEPORT,
        /**
         * Teleport the local player to another online player.
         */
        TO_PLAYER,
        /**
         * Bring another online player to the local player.
         */
        BRING,
        /**
         * Open the administrator zone editor.
         */
        ZONES,
        /** Temporarily reveal the entire map. */
        REVEAL_MAP,
        /** Temporarily reveal the region around the selected point. */
        REVEAL_AREA,
        /** Restore the character's normal exploration fog. */
        RESTORE_FOG,
        /**
         * Send a map ping visible to the local player's faction.
         */
        PING_FACTION,
        /**
         * Send a map ping visible to the local player's safehouse.
         */
        PING_HOUSE,
        /**
         * Share a map note with the local player's faction.
         */
        SHARE_FACTION,
        /**
         * Share a map note with the local player's safehouse.
         */
        SHARE_HOUSE
    }

    /**
     * A map action request produced by the map interface.
     *
     * @param action action to execute
     * @param point map point associated with the action, or null when the action has no point
     * @param text player name, note text, or an empty string when the action needs no text
     */
    record Request(Action action, MapScene.Point point, String text) {
    }
}
