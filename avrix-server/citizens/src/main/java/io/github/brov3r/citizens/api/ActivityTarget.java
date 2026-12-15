package io.github.brov3r.citizens.api;

/**
 * Optional world or inventory target for a citizen activity.
 * <p>
 * Door targets use only the opposite edge tile coordinates {@code x, y, z}. Container pickup uses
 * the actual signed item identifier in {@code itemId}, the actual tile object index in
 * {@code objectIndex} and the container index in {@code containerIndex}. Washing uses
 * {@code itemId} as the zero-based worn garment index. Every index or item identifier equal to
 * {@code -1} means unspecified.
 *
 * @param x world tile x coordinate of the target
 * @param y world tile y coordinate of the target
 * @param z world tile z level of the target
 * @param objectIndex actual tile object index, or -1 when unspecified; must be at least -1
 * @param containerIndex container index, or -1 when unspecified; must be at least -1
 * @param itemId actual signed item identifier for container pickup, zero-based worn garment index
 *               for washing, or -1 when unspecified
 */
public record ActivityTarget(int x, int y, int z, int objectIndex, int containerIndex, int itemId) {

    /**
     * Creates a validated activity target.
     *
     * @param x world tile x coordinate of the target
     * @param y world tile y coordinate of the target
     * @param z world tile z level of the target
     * @param objectIndex actual tile object index, or -1 when unspecified; must be at least -1
     * @param containerIndex container index, or -1 when unspecified; must be at least -1
     * @param itemId actual signed item identifier for container pickup, zero-based worn garment
     *               index for washing, or -1 when unspecified
     * @throws IllegalArgumentException if objectIndex or containerIndex is less than -1
     */
    public ActivityTarget {
        if (objectIndex < -1) {
            throw new IllegalArgumentException(
                    "objectIndex must be -1 or greater: " + objectIndex);
        }
        if (containerIndex < -1) {
            throw new IllegalArgumentException(
                    "containerIndex must be -1 or greater: " + containerIndex);
        }
    }
}
