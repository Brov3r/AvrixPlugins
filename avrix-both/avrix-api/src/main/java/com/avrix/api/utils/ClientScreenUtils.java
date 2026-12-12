package com.avrix.api.utils;

import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.iso.IsoCamera;
import zombie.iso.IsoObject;
import zombie.iso.IsoUtils;
import zombie.iso.PlayerCamera;

import java.util.Objects;

/**
 * Client-side helpers for screen geometry and world-to-screen coordinate conversion.
 * <p>
 * Viewport geometry describes the layout of a split-screen slot even when it is unoccupied.
 * Coordinate conversion and camera zoom require an active local player viewport.
 */
public final class ClientScreenUtils {

    private ClientScreenUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns the current game window width.
     *
     * @return window width in pixels
     */
    public static int getScreenWidth() {
        return Core.getInstance().getScreenWidth();
    }

    /**
     * Returns the current game window height.
     *
     * @return window height in pixels
     */
    public static int getScreenHeight() {
        return Core.getInstance().getScreenHeight();
    }

    /**
     * Returns the current game window aspect ratio.
     *
     * @return width-to-height ratio, or {@code 0} when the height is not available
     */
    public static float getAspectRatio() {
        int height = getScreenHeight();
        return height > 0 ? (float) getScreenWidth() / height : 0.0f;
    }

    /**
     * Returns the nominal left edge of a player viewport.
     *
     * @param playerIndex player index (0-3)
     * @return viewport left coordinate in pixels
     * @throws IllegalArgumentException if the player index is out of range
     */
    public static int getViewportLeft(int playerIndex) {
        validatePlayerIndex(playerIndex);
        return IsoCamera.getScreenLeft(playerIndex);
    }

    /**
     * Returns the nominal top edge of a player viewport.
     *
     * @param playerIndex player index (0-3)
     * @return viewport top coordinate in pixels
     * @throws IllegalArgumentException if the player index is out of range
     */
    public static int getViewportTop(int playerIndex) {
        validatePlayerIndex(playerIndex);
        return IsoCamera.getScreenTop(playerIndex);
    }

    /**
     * Returns the nominal width of a player viewport.
     *
     * @param playerIndex player index (0-3)
     * @return viewport width in pixels
     * @throws IllegalArgumentException if the player index is out of range
     */
    public static int getViewportWidth(int playerIndex) {
        validatePlayerIndex(playerIndex);
        return IsoCamera.getScreenWidth(playerIndex);
    }

    /**
     * Returns the nominal height of a player viewport.
     *
     * @param playerIndex player index (0-3)
     * @return viewport height in pixels
     * @throws IllegalArgumentException if the player index is out of range
     */
    public static int getViewportHeight(int playerIndex) {
        validatePlayerIndex(playerIndex);
        return IsoCamera.getScreenHeight(playerIndex);
    }

    /**
     * Returns the current camera zoom for a player.
     *
     * @param playerIndex player index (0-3)
     * @return positive zoom multiplier
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static float getZoom(int playerIndex) {
        return resolveZoom(requireActiveCamera(playerIndex));
    }

    /**
     * Converts a world position to screen coordinates.
     *
     * @param worldX      world X coordinate
     * @param worldY      world Y coordinate
     * @param worldZ      world Z coordinate (floor)
     * @param playerIndex player index (0-3)
     * @return screen position in pixels
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static ScreenPoint worldToScreen(float worldX, float worldY, float worldZ, int playerIndex) {
        PlayerCamera camera = requireActiveCamera(playerIndex);
        float zoom = resolveZoom(camera);
        float screenX = IsoCamera.getScreenLeft(playerIndex)
                + ((IsoUtils.XToScreen(worldX, worldY, worldZ, 0) - camera.getOffX()) / zoom);
        float screenY = IsoCamera.getScreenTop(playerIndex)
                + ((IsoUtils.YToScreen(worldX, worldY, worldZ, 0) - camera.getOffY()) / zoom);
        return new ScreenPoint(screenX, screenY);
    }

    /**
     * Converts the position of a world object to screen coordinates.
     *
     * @param object      world object
     * @param playerIndex player index (0-3)
     * @return screen position in pixels
     * @throws NullPointerException     if {@code object} is {@code null}
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static ScreenPoint worldToScreen(IsoObject object, int playerIndex) {
        Objects.requireNonNull(object, "object");
        return worldToScreen(object.getX(), object.getY(), object.getZ(), playerIndex);
    }

    /**
     * Converts the horizontal position of a world position to a screen X coordinate.
     *
     * @param worldX      world X coordinate
     * @param worldY      world Y coordinate
     * @param worldZ      world Z coordinate (floor)
     * @param playerIndex player index (0-3)
     * @return screen X coordinate in pixels
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static float worldToScreenX(float worldX, float worldY, float worldZ, int playerIndex) {
        return worldToScreen(worldX, worldY, worldZ, playerIndex).x();
    }

    /**
     * Converts the vertical position of a world position to a screen Y coordinate.
     *
     * @param worldX      world X coordinate
     * @param worldY      world Y coordinate
     * @param worldZ      world Z coordinate (floor)
     * @param playerIndex player index (0-3)
     * @return screen Y coordinate in pixels
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static float worldToScreenY(float worldX, float worldY, float worldZ, int playerIndex) {
        return worldToScreen(worldX, worldY, worldZ, playerIndex).y();
    }

    /**
     * Converts screen coordinates to a world position on the given floor.
     *
     * @param screenX     screen X coordinate in pixels
     * @param screenY     screen Y coordinate in pixels
     * @param floor       world floor
     * @param playerIndex player index (0-3)
     * @return world position
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static WorldPoint screenToWorld(float screenX, float screenY, int floor, int playerIndex) {
        PlayerCamera camera = requireActiveCamera(playerIndex);
        float zoom = resolveZoom(camera);
        float localX = (screenX - IsoCamera.getScreenLeft(playerIndex)) * zoom;
        float localY = (screenY - IsoCamera.getScreenTop(playerIndex)) * zoom;
        // The PlayerCamera inverse truncates to integer pixels; the indexed IsoUtils inverse does not.
        return new WorldPoint(
                IsoUtils.XToIso(playerIndex, localX, localY, floor),
                IsoUtils.YToIso(playerIndex, localX, localY, floor),
                floor
        );
    }

    /**
     * Converts a screen X coordinate to a world X coordinate on the given floor.
     *
     * @param screenX     screen X coordinate in pixels
     * @param screenY     screen Y coordinate in pixels
     * @param floor       world floor
     * @param playerIndex player index (0-3)
     * @return world X coordinate
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static float screenToWorldX(float screenX, float screenY, int floor, int playerIndex) {
        return screenToWorld(screenX, screenY, floor, playerIndex).x();
    }

    /**
     * Converts a screen Y coordinate to a world Y coordinate on the given floor.
     *
     * @param screenX     screen X coordinate in pixels
     * @param screenY     screen Y coordinate in pixels
     * @param floor       world floor
     * @param playerIndex player index (0-3)
     * @return world Y coordinate
     * @throws IllegalArgumentException if the player index is out of range
     * @throws IllegalStateException    if the player viewport is not active
     */
    public static float screenToWorldY(float screenX, float screenY, int floor, int playerIndex) {
        return screenToWorld(screenX, screenY, floor, playerIndex).y();
    }

    /**
     * Checks whether the screen position lies inside an active player viewport.
     *
     * @param screen      screen position
     * @param playerIndex player index (0-3)
     * @return {@code true} if the slot is active and the point is within its viewport bounds
     * @throws IllegalArgumentException if the point is non-null and the player index is out of range
     */
    public static boolean isOnScreen(ScreenPoint screen, int playerIndex) {
        if (screen == null) {
            return false;
        }

        validatePlayerIndex(playerIndex);
        if (!hasActiveViewport(playerIndex)) {
            return false;
        }

        int left = IsoCamera.getScreenLeft(playerIndex);
        int top = IsoCamera.getScreenTop(playerIndex);
        return screen.x() >= left
                && screen.x() < left + IsoCamera.getScreenWidth(playerIndex)
                && screen.y() >= top
                && screen.y() < top + IsoCamera.getScreenHeight(playerIndex);
    }

    /**
     * Resolves the camera for an active viewport.
     *
     * @param playerIndex player index (0-3)
     * @return camera for the occupied slot
     */
    private static PlayerCamera requireActiveCamera(int playerIndex) {
        validatePlayerIndex(playerIndex);
        if (!hasActiveViewport(playerIndex)) {
            throw new IllegalStateException("Player viewport " + playerIndex + " is not active");
        }
        return IsoCamera.cameras[playerIndex];
    }

    private static boolean hasActiveViewport(int playerIndex) {
        return playerIndex < IsoPlayer.numPlayers
                && IsoPlayer.players[playerIndex] != null
                && IsoCamera.cameras[playerIndex] != null
                && IsoCamera.getScreenWidth(playerIndex) > 0
                && IsoCamera.getScreenHeight(playerIndex) > 0;
    }

    /**
     * Validates a split-screen player index.
     *
     * @param playerIndex player index (0-3)
     */
    private static void validatePlayerIndex(int playerIndex) {
        if (playerIndex < 0 || playerIndex >= IsoCamera.cameras.length) {
            throw new IllegalArgumentException("Player index must be between 0 and "
                    + (IsoCamera.cameras.length - 1) + ": " + playerIndex);
        }
    }

    /**
     * Resolves the effective zoom, falling back to the camera zoom when needed.
     *
     * @param camera player camera
     * @return positive zoom multiplier
     */
    private static float resolveZoom(PlayerCamera camera) {
        float zoom = Core.getInstance().getZoom(camera.playerIndex);
        if (zoom > 0.0f && Float.isFinite(zoom)) {
            return zoom;
        }
        return camera.zoom > 0.0f && Float.isFinite(camera.zoom) ? camera.zoom : 1.0f;
    }

    /**
     * Screen-space position in pixels.
     *
     * @param x horizontal coordinate
     * @param y vertical coordinate
     */
    public record ScreenPoint(float x, float y) {
    }

    /**
     * World-space position on a specific floor.
     *
     * @param x horizontal world coordinate
     * @param y vertical world coordinate
     * @param z world floor
     */
    public record WorldPoint(float x, float y, int z) {
    }
}
