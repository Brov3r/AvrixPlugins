package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapAccess}.
 */
class MapAccessTest {
    @Test
    void prohibitedWorldMapAlsoBlocksRequestedMinimap() {
        MapAccess access = new MapAccess(false, false);

        assertFalse(access.allowed());
        assertFalse(access.miniVisible(false));
        assertFalse(access.miniVisible(true));
    }

    @Test
    void tutorialDisablesMapsEvenWhenWorldMapIsAllowed() {
        MapAccess access = new MapAccess(true, true);

        assertFalse(access.allowed());
        assertFalse(access.miniVisible(false));
        assertFalse(access.miniVisible(true));
    }

    @Test
    void miniMapIsIndependentlyTogglableWhenMapsAreAllowed() {
        MapAccess access = new MapAccess(false, true);

        assertTrue(access.allowed());
        assertTrue(access.miniVisible(true));
        assertFalse(access.miniVisible(false));
    }

    @Test
    void remotePlayerWithoutFullDataIsHiddenEvenWhenPrivileged() {
        assertFalse(MapAccess.remoteVisible(4, false, false, true, true, true, true));
        assertFalse(MapAccess.remoteVisible(2, false, true, true, true, true, true));
    }

    @Test
    void remotePlayerVisibilityModesFollowVanillaRules() {
        assertFalse(MapAccess.remoteVisible(1, true, false, false, true, true, true));
        assertFalse(MapAccess.remoteVisible(0, true, false, false, true, true, true));
        assertFalse(MapAccess.remoteVisible(5, true, false, false, true, true, true));

        assertTrue(MapAccess.remoteVisible(2, true, false, false, true, false, false));
        assertFalse(MapAccess.remoteVisible(2, true, false, false, false, true, true));

        assertTrue(MapAccess.remoteVisible(3, true, false, false, true, false, false));
        assertTrue(MapAccess.remoteVisible(3, true, false, false, false, true, false));
        assertFalse(MapAccess.remoteVisible(3, true, false, false, false, false, true));

        assertTrue(MapAccess.remoteVisible(4, true, false, false, false, false, true));
        assertFalse(MapAccess.remoteVisible(4, true, false, false, true, true, false));
    }

    @Test
    void privilegeOverridesModeAndVisibilityFilters() {
        assertTrue(MapAccess.remoteVisible(1, true, false, true, false, false, false));
        assertTrue(MapAccess.remoteVisible(2, true, false, true, false, false, false));
        assertTrue(MapAccess.remoteVisible(4, true, false, true, false, false, false));
    }

    @Test
    void invisibleRemotePlayerRequiresPrivilege() {
        assertTrue(MapAccess.remoteVisible(1, true, true, true, false, false, false));
        assertFalse(MapAccess.remoteVisible(4, true, true, false, true, true, true));
        assertFalse(MapAccess.remoteVisible(2, true, true, false, true, true, true));
    }
}
