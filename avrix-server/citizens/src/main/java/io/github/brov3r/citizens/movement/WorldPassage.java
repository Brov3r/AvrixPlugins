package io.github.brov3r.citizens.movement;

import java.util.List;

import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.properties.IsoPropertyType;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.areas.SafeHouse;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoWindow;
import zombie.network.GameServer;
import zombie.network.ServerMap;

/**
 * Server world door or window passage backed by one vanilla game object.
 */
final class WorldPassage implements Passage {

    private final int x;
    private final int y;
    private final int nx;
    private final int ny;
    private final int z;
    private final int ownerX;
    private final int ownerY;
    private final boolean north;
    private final IsoDoor door;
    private final IsoWindow window;
    private boolean openedByUs;
    private boolean requireUnlocked;

    /**
     * Creates a passage bound to one validated door or window object.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @param north whether the crossed edge is a north/south edge
     * @param owner square that owns the crossed edge
     * @param object backing door or window object
     */
    private WorldPassage(int x, int y, int nx, int ny, int z, boolean north,
            IsoGridSquare owner, IsoObject object) {
        this.x = x;
        this.y = y;
        this.nx = nx;
        this.ny = ny;
        this.z = z;
        this.ownerX = owner.x;
        this.ownerY = owner.y;
        this.north = north;
        this.door = object instanceof IsoDoor ? (IsoDoor) object : null;
        this.window = object instanceof IsoWindow ? (IsoWindow) object : null;
    }

    /**
     * Looks up a usable door or window passage on a blocked cardinal edge without changing the world.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @return fresh passage descriptor for the edge, or null when the edge is not a usable passage
     */
    static Passage lookup(int x, int y, int nx, int ny, int z) {
        return lookup(x, y, nx, ny, z, false);
    }

    /**
     * Looks up an ordinary door on a cardinal edge regardless of its open or closed state.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @return door passage descriptor, or null when the edge has no ordinary door
     */
    static WorldPassage lookupDoor(int x, int y, int nx, int ny, int z) {
        return lookup(x, y, nx, ny, z, true);
    }

    private static WorldPassage lookup(int x, int y, int nx, int ny, int z,
                                       boolean doorsOnly) {
        int dx = nx - x;
        int dy = ny - y;
        if (Math.abs(dx) + Math.abs(dy) != 1) {
            return null;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return null;
        }
        IsoGridSquare from = map.getGridSquare(x, y, z);
        IsoGridSquare to = map.getGridSquare(nx, ny, z);
        if (!WorldGrid.walkable(from) || !WorldGrid.walkable(to)) {
            return null;
        }
        boolean northSide = WorldGrid.isNorthSide(dx, dy);
        IsoGridSquare owner = WorldGrid.usesSourceSquare(dx, dy) ? from : to;
        IsoGridSquare opposite = owner == from ? to : from;
        IsoObject candidate = findCandidate(from, to);
        if (candidate == null) {
            return null;
        }
        Current current = new Current(from, to, owner, opposite);
        if (!edgeClear(current, candidate, northSide)) {
            return null;
        }
        if (candidate instanceof IsoDoor) {
            IsoDoor candidateDoor = (IsoDoor) candidate;
            if (!doorsOnly && (!doorValid(candidateDoor, current, northSide, false)
                    || !doorAccessAllowed(from, candidateDoor, current))) {
                return null;
            }
        } else {
            if (doorsOnly) {
                return null;
            }
            IsoWindow candidateWindow = (IsoWindow) candidate;
            if (!windowValid(candidateWindow, current, northSide)
                    || !windowAccessAllowed(from, candidateWindow)) {
                return null;
            }
            if (candidateWindow.IsOpen() && !candidateWindow.canClimbThrough(null)) {
                return null;
            }
        }
        return new WorldPassage(x, y, nx, ny, z, northSide, owner, candidate);
    }

    /**
     * Opens or closes the bound door after the same access, occupancy and attachment validation
     * used by navigator passages.
     *
     * @param actor character toggling the door, must not be null
     * @param open true to open the door, false to close it
     * @return true when the door is in the requested state after validation
     */
    boolean interactDoor(IsoPlayer actor, boolean open) {
        if (door == null) {
            return false;
        }
        if (open) {
            return openDoor(actor);
        }
        return closeDoor(actor);
    }

    /**
     * Returns whether this passage is a window that must be climbed through.
     *
     * @return true for a window passage, false for a door passage
     */
    @Override
    public boolean window() {
        return window != null;
    }

    /**
     * Returns whether another passage descriptor represents the same opening and direction.
     *
     * @param other passage descriptor to compare, may be null
     * @return true when both descriptors share the same backing object and directed edge geometry
     */
    @Override
    public boolean sameOpening(Passage other) {
        if (other == this) {
            return true;
        }
        if (!(other instanceof WorldPassage)) {
            return false;
        }
        WorldPassage that = (WorldPassage) other;
        if (x != that.x || y != that.y || nx != that.nx || ny != that.ny || z != that.z) {
            return false;
        }
        return object() == that.object() && object() != null;
    }

    /**
     * Opens this passage for the given character and verifies that the crossing is traversable.
     * <p>
     * An already open passage is preserved rather than toggled closed. Vanilla door and window
     * toggles perform their own server synchronization.
     *
     * @param actor character opening the passage; must not be null
     * @return true when the passage is open and traversable for the given character after this call
     */
    @Override
    public boolean open(IsoPlayer actor) {
        if (actor == null) {
            return false;
        }
        if (door != null) {
            return openDoor(actor);
        }
        if (window != null) {
            return openWindow(actor);
        }
        return false;
    }

    /**
     * Revalidates that this passage is the same attached open object and remains clear to cross.
     *
     * @return true when the passage is loaded, unobstructed, open, and traversable
     */
    @Override
    public boolean clear() {
        Current current = current();
        if (current == null) {
            return false;
        }
        if (door != null) {
            return doorValid(door, current, north, true)
                    && edgeClear(current, door, north)
                    && WorldGrid.canStep(x, y, nx, ny, z);
        }
        if (window != null) {
            return windowValid(window, current, north)
                    && window.IsOpen()
                    && edgeClear(current, window, north)
                    && window.canClimbThrough(null);
        }
        return false;
    }

    /**
     * Closes this passage only when this passage opened it and it is still the same unchanged object.
     * <p>
     * Pre-opened passages are left untouched, and closing is skipped while another character is
     * using or traversing the opening. The owned-open state is consumed once per close call.
     *
     * @param actor character closing the passage; must not be null
     */
    @Override
    public void close(IsoPlayer actor) {
        if (!openedByUs) {
            return;
        }
        openedByUs = false;
        if (actor == null || !isOpenObject()) {
            return;
        }
        if (door != null) {
            closeDoor(actor);
        } else if (window != null) {
            closeWindow(actor);
        }
    }

    /**
     * Restricts this route's door descriptor to doors that stay unlocked until opened.
     *
     * @return this descriptor for an unlocked door, otherwise null
     */
    @Override
    public Passage autonomousDoor() {
        if (door == null || door.isLocked() || door.isLockedByKey() || door.isForceLocked()
                || SafeHouse.getSafeHouse(door.getSquare()) != null) {
            return null;
        }
        requireUnlocked = true;
        return this;
    }

    private boolean openDoor(IsoPlayer actor) {
        if (!doorActorUsable(actor)) {
            return false;
        }
        Current current = current();
        if (current == null) {
            return false;
        }
        IsoGridSquare actorSquare = actor.getCurrentSquare();
        if (requireUnlocked && SafeHouse.getSafeHouse(current.to) != null) {
            return false;
        }
        if ((door.isLocked() || door.isLockedByKey())
                && (requireUnlocked || actorSquare == null || actorSquare != current.from)) {
            return false;
        }
        if (!doorAccessAllowed(actorSquare, door, current)) {
            return false;
        }
        if (door.isOpen()) {
            return doorValid(door, current, north, true)
                    && edgeClear(current, door, north)
                    && WorldGrid.canStep(x, y, nx, ny, z);
        }
        if (!doorValid(door, current, north, false) || !edgeClear(current, door, north)) {
            return false;
        }
        door.ToggleDoor(actor);
        if (door.isOpen()) {
            Current after = current();
            if (after != null
                    && doorValid(door, after, north, true)
                    && edgeClear(after, door, north)
                    && WorldGrid.canStep(x, y, nx, ny, z)) {
                openedByUs = true;
                return true;
            }
            Current rollback = current();
            if (rollback != null && door.isOpen()) {
                door.ToggleDoor(actor);
            }
        }
        return false;
    }

    private boolean openWindow(IsoPlayer actor) {
        Current current = current();
        if (current == null) {
            return false;
        }
        IsoGridSquare actorSquare = actor.getCurrentSquare();
        if (window.isLocked() && (actorSquare == null || actorSquare != current.from)) {
            return false;
        }
        if (!windowAccessAllowed(actorSquare, window)) {
            return false;
        }
        if (!windowValid(window, current, north) || !edgeClear(current, window, north)) {
            return false;
        }
        if (window.IsOpen()) {
            return window.canClimbThrough(actor);
        }
        if (window.getFirstCharacterClosing() != null
                || !IsoWindow.canClimbThroughHelper(actor, current.owner, current.opposite, north)) {
            return false;
        }
        window.ToggleWindow(actor);
        if (window.IsOpen()) {
            Current after = current();
            if (after != null
                    && windowValid(window, after, north)
                    && edgeClear(after, window, north)
                    && window.canClimbThrough(actor)) {
                openedByUs = true;
                return true;
            }
            Current rollback = current();
            if (rollback != null && window.IsOpen()
                    && window.getFirstCharacterClimbingThrough() == null
                    && window.getFirstCharacterClosing() == null) {
                window.ToggleWindow(actor);
            }
        }
        return false;
    }

    private boolean closeDoor(IsoPlayer actor) {
        if (!doorActorUsable(actor)) {
            return false;
        }
        Current current = current();
        if (current == null) {
            return false;
        }
        if (!doorAccessAllowed(actor.getCurrentSquare(), door, current)
                || !doorValid(door, current, north, true)
                || !edgeClear(current, door, north)
                || !WorldGrid.canStep(x, y, nx, ny, z)) {
            return false;
        }
        if (hasOtherCharacter(current.from, actor) || hasOtherCharacter(current.to, actor)) {
            return false;
        }
        door.ToggleDoor(actor);
        return !door.isOpen();
    }

    private void closeWindow(IsoPlayer actor) {
        Current current = current();
        if (current == null) {
            return;
        }
        if (!windowValid(window, current, north)
                || !window.IsOpen()
                || !edgeClear(current, window, north)
                || !window.canClimbThrough(null)) {
            return;
        }
        if (window.getFirstCharacterClimbingThrough() != null
                || window.getFirstCharacterClosing() != null) {
            return;
        }
        window.ToggleWindow(actor);
    }

    /**
     * Resolves the currently loaded edge squares and verifies the original object is still attached.
     *
     * @return loaded edge state, or null when either square or the passage attachment is no longer valid
     */
    private Current current() {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return null;
        }
        IsoGridSquare from = map.getGridSquare(x, y, z);
        IsoGridSquare to = map.getGridSquare(nx, ny, z);
        if (!WorldGrid.walkable(from) || !WorldGrid.walkable(to)) {
            return null;
        }
        int dx = nx - x;
        int dy = ny - y;
        IsoGridSquare owner = WorldGrid.usesSourceSquare(dx, dy) ? from : to;
        IsoGridSquare opposite = owner == from ? to : from;
        if (owner.x != ownerX || owner.y != ownerY || owner.z != z) {
            return null;
        }
        if (!attached(owner)) {
            return null;
        }
        return new Current(from, to, owner, opposite);
    }

    private boolean attached(IsoGridSquare owner) {
        IsoObject object = object();
        if (object == null || object.getSquare() != owner || object.getObjectIndex() < 0) {
            return false;
        }
        if (!owner.getSpecialObjects().contains(object)) {
            return false;
        }
        if (door != null) {
            return door.isNorth() == north;
        }
        if (window != null) {
            return window.isNorth() == north;
        }
        return false;
    }

    private IsoObject object() {
        if (door != null) {
            return door;
        }
        return window;
    }

    private boolean isOpenObject() {
        if (door != null) {
            return door.isOpen();
        }
        return window != null && window.IsOpen();
    }

    private static IsoObject findCandidate(IsoGridSquare from, IsoGridSquare to) {
        IsoObject doorObject = from.getDoorTo(to);
        IsoWindow window = from.getWindowTo(to);
        if ((doorObject == null) == (window == null)) {
            return null;
        }
        if (doorObject != null) {
            return doorObject instanceof IsoDoor ? doorObject : null;
        }
        return window;
    }

    private static boolean edgeClear(Current current, IsoObject candidate, boolean northSide) {
        if (current.from.isWallTo(current.to)
                || current.from.isStairBlockedTo(current.to)
                || WorldGrid.hasFenceFlags(current.owner, northSide)) {
            return false;
        }
        if (current.from.getWindowFrameTo(current.to) != null) {
            return false;
        }
        if (candidate instanceof IsoDoor && current.from.isWindowTo(current.to)) {
            return false;
        }
        if (candidate instanceof IsoWindow && current.from.isDoorBlockedTo(current.to)) {
            return false;
        }
        return specialObjectsClear(current.from, current.to, candidate);
    }

    private static boolean specialObjectsClear(IsoGridSquare square, IsoGridSquare from,
            IsoGridSquare to, IsoObject candidate) {
        List<IsoObject> special = square.getSpecialObjects();
        for (int i = 0; i < special.size(); i++) {
            IsoObject object = special.get(i);
            if (object != null && object != candidate && object.TestCollide(null, from, to)) {
                return false;
            }
        }
        return true;
    }

    private static boolean specialObjectsClear(IsoGridSquare from, IsoGridSquare to,
            IsoObject candidate) {
        return specialObjectsClear(from, from, to, candidate)
                && specialObjectsClear(to, from, to, candidate);
    }

    private static boolean doorValid(IsoDoor door, Current current, boolean northSide,
            boolean expectedOpen) {
        if (door.getSquare() != current.owner || door.isNorth() != northSide) {
            return false;
        }
        if (door.isOpen() != expectedOpen) {
            return false;
        }
        if (door.isDestroyed() || door.isBarricaded()) {
            return false;
        }
        if (door.isForceLocked()) {
            return false;
        }
        if (hasCustomLock(door)) {
            return false;
        }
        if (door.isGarageDoor()
                || door.hasProperty(IsoPropertyType.DOUBLE_DOOR)
                || IsoDoor.getDoubleDoorIndex(door) != -1) {
            return false;
        }
        if (door.isHoppable() || door.getSprite() == null) {
            return false;
        }
        return !GameServer.server || !door.isObstructed();
    }

    private static boolean windowValid(IsoWindow window, Current current, boolean northSide) {
        if (window.getSquare() != current.owner || window.isNorth() != northSide) {
            return false;
        }
        if (window.isDestroyed() || window.isSmashed() || window.isGlassRemoved()) {
            return false;
        }
        if (window.getHealth() <= 0 || window.isInvincible()) {
            return false;
        }
        if (!window.canOpen()) {
            return false;
        }
        if (window.isPermaLocked()) {
            return false;
        }
        return window.getOpenSprite() != null;
    }

    private static boolean hasCustomLock(IsoDoor door) {
        if (!door.hasModData()) {
            return false;
        }
        Object value = door.getModData().rawget("CustomLock");
        return Boolean.TRUE.equals(value);
    }

    private static boolean doorAccessAllowed(IsoGridSquare actorSquare, IsoDoor door,
            Current current) {
        boolean actorOutside = actorSquare == null || actorSquare.isOutside();
        Object actorRoom = actorSquare == null ? null : actorSquare.getRoom();
        return PassageAccess.doorAllowed(door.isLocked() || door.isLockedByKey(), true,
                actorOutside, actorRoom, current.owner.getRoom(), current.opposite.getRoom());
    }

    private static boolean windowAccessAllowed(IsoGridSquare actorSquare, IsoWindow window) {
        boolean exterior = actorSquare == null || actorSquare.has(IsoFlagType.exterior);
        return PassageAccess.windowAllowed(window.isLocked(), exterior);
    }

    private static boolean doorActorUsable(IsoPlayer actor) {
        if (actor == null || actor.getInventory() == null) {
            return false;
        }
        return !GameServer.server || actor.getRole() != null;
    }

    private static boolean hasOtherCharacter(IsoGridSquare square, IsoPlayer actor) {
        List<IsoMovingObject> moving = square.getMovingObjects();
        for (int i = 0; i < moving.size(); i++) {
            IsoMovingObject object = moving.get(i);
            if (object instanceof IsoGameCharacter && object != actor) {
                return true;
            }
        }
        return false;
    }

    private record Current(IsoGridSquare from, IsoGridSquare to,
            IsoGridSquare owner, IsoGridSquare opposite) {
    }
}
