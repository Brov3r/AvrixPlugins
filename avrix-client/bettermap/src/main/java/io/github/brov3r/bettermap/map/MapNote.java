package io.github.brov3r.bettermap.map;

/**
 * Immutable map annotation captured from the vanilla world map symbols.
 *
 * @param name display text of a note or symbol id of a texture marker
 * @param point anchor position in map coordinates
 * @param town true for vanilla named points of interest: town, building and place labels
 * @param shared true when the symbol is shared through the multiplayer network
 */
record MapNote(String name, MapScene.Point point, boolean town, boolean shared) {
}
