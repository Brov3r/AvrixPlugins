package io.github.brov3r.citizens.npc;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic in-memory loaded-world view used by survival goal tests.
 */
final class FakeGoalWorld implements GoalWorld {

    private final Map<Tile, Cell> cells = new HashMap<>();
    private final Set<Edge> blockedEdges = new HashSet<>();
    private final Set<Edge> doorEdges = new HashSet<>();
    private final Set<Tile> clues = new HashSet<>();
    private boolean cold;
    private float timeOfDay = 12f;
    private boolean raining;
    private int loadedCalls;
    private int walkableCalls;

    FakeGoalWorld walkableExterior(int x, int y, int z) {
        cells.put(new Tile(x, y, z), new Cell(true, false, 0L, 0));
        return this;
    }

    FakeGoalWorld interiorFloor(int x, int y, int z, long room) {
        cells.put(new Tile(x, y, z), new Cell(true, true, room, 0));
        return this;
    }

    FakeGoalWorld container(int x, int y, int z, long room, int mask) {
        cells.put(new Tile(x, y, z), new Cell(false, true, room, mask));
        return this;
    }

    FakeGoalWorld time(float value) {
        this.timeOfDay = value;
        return this;
    }

    FakeGoalWorld rain(boolean value) {
        this.raining = value;
        return this;
    }

    FakeGoalWorld cold(boolean value) {
        cold = value;
        return this;
    }

    FakeGoalWorld clueAt(int x, int y, int z) {
        clues.add(new Tile(x, y, z));
        return walkableExterior(x, y, z);
    }

    /**
     * Checks the configured temperature condition.
     *
     * @return true when survivors need warmth
     */
    @Override
    public boolean cold() {
        return cold;
    }

    /**
     * Checks whether a tile contains evidence.
     *
     * @param x tile column
     * @param y tile row
     * @param z floor number
     * @return true for a marked tile
     */
    @Override
    public boolean clue(int x, int y, int z) {
        return clues.contains(new Tile(x, y, z));
    }

    FakeGoalWorld block(int sourceX, int sourceY, int targetX, int targetY, int z) {
        blockedEdges.add(new Edge(sourceX, sourceY, targetX, targetY, z));
        blockedEdges.add(new Edge(targetX, targetY, sourceX, sourceY, z));
        return this;
    }

    FakeGoalWorld door(int sourceX, int sourceY, int targetX, int targetY, int z) {
        block(sourceX, sourceY, targetX, targetY, z);
        doorEdges.add(new Edge(sourceX, sourceY, targetX, targetY, z));
        doorEdges.add(new Edge(targetX, targetY, sourceX, sourceY, z));
        return this;
    }

    int loadedCalls() {
        return loadedCalls;
    }

    void resetLoadedCalls() {
        loadedCalls = 0;
    }

    int walkableCalls() {
        return walkableCalls;
    }

    @Override
    public boolean loaded(int x, int y, int z) {
        loadedCalls++;
        return cells.containsKey(new Tile(x, y, z));
    }

    @Override
    public boolean walkable(int x, int y, int z) {
        walkableCalls++;
        Cell cell = cells.get(new Tile(x, y, z));
        return cell != null && cell.walkable();
    }

    @Override
    public boolean interior(int x, int y, int z) {
        Cell cell = cells.get(new Tile(x, y, z));
        return cell != null && cell.interior();
    }

    @Override
    public long roomKey(int x, int y, int z) {
        Cell cell = cells.get(new Tile(x, y, z));
        return cell != null && cell.interior() ? cell.room() : 0L;
    }

    @Override
    public int containerMask(int x, int y, int z) {
        Cell cell = cells.get(new Tile(x, y, z));
        return cell == null ? 0 : cell.mask();
    }

    @Override
    public boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z) {
        Cell source = cells.get(new Tile(sourceX, sourceY, z));
        if (source == null || !source.walkable()
                || !cells.containsKey(new Tile(targetX, targetY, z))) {
            return false;
        }
        return !blockedEdges.contains(new Edge(sourceX, sourceY, targetX, targetY, z));
    }

    @Override
    public boolean routeAccessible(int sourceX, int sourceY, int targetX, int targetY, int z) {
        if (approachable(sourceX, sourceY, targetX, targetY, z)) {
            return true;
        }
        if (!doorEdges.contains(new Edge(sourceX, sourceY, targetX, targetY, z))) {
            return false;
        }
        Cell source = cells.get(new Tile(sourceX, sourceY, z));
        Cell target = cells.get(new Tile(targetX, targetY, z));
        return source != null && target != null && source.walkable() && target.walkable();
    }

    @Override
    public float timeOfDay() {
        return timeOfDay;
    }

    @Override
    public boolean raining() {
        return raining;
    }

    private record Tile(int x, int y, int z) {
    }

    private record Cell(boolean walkable, boolean interior, long room, int mask) {
    }

    private record Edge(int sourceX, int sourceY, int targetX, int targetY, int z) {
    }
}
