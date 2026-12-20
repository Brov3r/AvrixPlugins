package io.github.brov3r.bettermap.map;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/**
 * Monochrome coverage masks for map markers, independent of the game's multisample settings.
 */
enum MarkerMask {
    /** Circular spot for places, players and numbered route stops. */
    DISC,
    /** Teardrop anchored at the saved location. */
    PIN,
    /** East-facing pointer rotated to the current heading. */
    ARROW,
    /** Top-down car with a wider windshield towards the front. */
    CAR,
    /** Centered symbol for map notes. */
    DIAMOND;

    BufferedImage raster(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(Color.WHITE);
            graphics.scale(size / 32.0, size / 32.0);
            graphics.fill(shape());
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private Shape shape() {
        // Leave a transparent border for bilinear sampling, including at the tip of a rotated arrow.
        if (this == DISC) {
            return new Ellipse2D.Double(1, 1, 30, 30);
        }
        Path2D.Float path = new Path2D.Float();
        if (this == PIN) {
            path.moveTo(16, 31);
            path.curveTo(13, 27, 4, 20, 4, 13);
            path.curveTo(4, 6, 9, 1, 16, 1);
            path.curveTo(23, 1, 28, 6, 28, 13);
            path.curveTo(28, 20, 19, 27, 16, 31);
        } else if (this == CAR) {
            path.setWindingRule(Path2D.WIND_EVEN_ODD);
            path.moveTo(6, 7);
            path.quadTo(2, 7, 2, 12);
            path.lineTo(2, 20);
            path.quadTo(2, 25, 6, 25);
            path.lineTo(24, 25);
            path.quadTo(30, 25, 30, 19);
            path.lineTo(30, 13);
            path.quadTo(30, 7, 24, 7);
            path.closePath();
            path.moveTo(18, 11);
            path.lineTo(23, 9);
            path.quadTo(25, 16, 23, 23);
            path.lineTo(18, 21);
            path.closePath();
            path.moveTo(6, 10);
            path.lineTo(10, 11);
            path.lineTo(10, 21);
            path.lineTo(6, 22);
        } else if (this == DIAMOND) {
            path.moveTo(16, 1);
            path.lineTo(31, 16);
            path.lineTo(16, 31);
            path.lineTo(1, 16);
        } else {
            path.moveTo(31, 16);
            path.lineTo(4, 5);
            path.lineTo(9, 16);
            path.lineTo(4, 27);
        }
        path.closePath();
        return path;
    }
}
