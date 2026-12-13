package io.github.brov3r.survivex.backup;

/**
 * Inclusive chunk coordinate inside a Project Zomboid world.
 * <p>
 * Build 42 uses eight squares per chunk side, as defined by
 * {@code IsoChunkMap.CHUNK_SIZE_IN_SQUARES}. A point is always a chunk index, never a square.
 *
 * @param x horizontal chunk index
 * @param y vertical chunk index
 */
record ChunkPoint(int x, int y) {
}
