package io.github.brov3r.bettermap.map;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkerMaskTest {
    @Test
    void markerEdgesHavePartialCoverageAndTransparentMarginsAtBothDensities() {
        for (MarkerMask mask : MarkerMask.values()) {
            for (int size : new int[] {24, 48}) {
                BufferedImage image = mask.raster(size);
                int edges = 0;
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int alpha = image.getRGB(x, y) >>> 24;
                        if (alpha > 0 && alpha < 255) {
                            edges++;
                        }
                        if (x == 0 || y == 0 || x == size - 1 || y == size - 1) {
                            assertTrue(alpha < 255, mask.name());
                        }
                    }
                }
                assertEquals(255, image.getRGB(size / 2, size / 2) >>> 24);
                assertTrue(edges >= size, mask.name());
            }
        }
    }

    @Test
    void pinTipTapersToTheLocationBelowTheHead() {
        BufferedImage pin = MarkerMask.PIN.raster(32);
        assertEquals(255, pin.getRGB(6, 13) >>> 24);
        assertEquals(0, pin.getRGB(6, 26) >>> 24);
        assertTrue((pin.getRGB(16, 29) >>> 24) > 0);
        assertEquals(0, pin.getRGB(16, 31) >>> 24);
    }
}
