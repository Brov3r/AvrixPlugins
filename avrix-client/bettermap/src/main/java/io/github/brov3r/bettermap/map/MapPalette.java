package io.github.brov3r.bettermap.map;

import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;

/**
 * Immutable color palette for a single map theme.
 * <p>
 * Colors are muted and map-like: parchment, sage forests, blue water, amber highways and
 * off-white streets with distinct building fills, shadows and outlines. Solid paints are
 * prebuilt so drawing does not allocate paints per shape.
 */
final class MapPalette {
    private static final MapPalette CLASSIC_PALETTE = new MapPalette(MapSession.Theme.CLASSIC);
    private static final MapPalette MODERN_PALETTE = new MapPalette(MapSession.Theme.MODERN);
    private static final MapPalette DARK_PALETTE = new MapPalette(MapSession.Theme.DARK);
    private static final MapPalette MILITARY_PALETTE = new MapPalette(MapSession.Theme.MILITARY);

    private final Color landColor;
    private final Color waterColor;
    private final Color forestColor;
    private final Color parkColor;
    private final Color fogColor;
    private final Color houseColor;
    private final Color shopColor;
    private final Color civicColor;
    private final Color industryColor;
    private final Color roadMajorColor;
    private final Color roadMinorColor;
    private final Color labelColor;
    private final Color haloColor;

    private final Paint landFill;
    private final Paint waterFill;
    private final Paint forestFill;
    private final Paint parkFill;
    private final Paint fogFill;
    private final Paint houseFill;
    private final Paint shopFill;
    private final Paint civicFill;
    private final Paint industryFill;
    private final Paint buildingShadowFill;
    private final Paint buildingOutlineStroke;
    private final Paint roadMajorFill;
    private final Paint roadMajorCasingStroke;
    private final Paint roadMinorFill;
    private final Paint roadMinorCasingStroke;
    private final Paint routeStroke;
    private final Paint routeCasingStroke;
    private final Paint pinFill;
    private final Paint playerLocalFill;
    private final Paint playerRemoteFill;
    private final Paint markerOutlineStroke;

    private MapPalette(MapSession.Theme theme) {
        Color landBase;
        Color waterBase;
        Color forestBase;
        Color parkBase;
        Color fogBase;
        Color houseBase;
        Color shopBase;
        Color civicBase;
        Color industryBase;
        Color shadowColor;
        Color outlineColor;
        Color majorRoad;
        Color majorCasing;
        Color minorRoad;
        Color minorCasing;
        Color routeColor;
        Color routeCasingColor;
        Color textColor;
        Color haloText;
        Color markerOutlineColor;
        Color pinColor;
        Color localColor;
        Color remoteColor;

        switch (theme == null ? MapSession.Theme.CLASSIC : theme) {
            case MODERN -> {
                landBase = Color.fromRgb(0xE9EDEF);
                waterBase = Color.fromRgb(0xA3C9E0);
                forestBase = Color.fromRgb(0xA9C8B3);
                parkBase = Color.fromRgb(0xC6DCCB);
                fogBase = Color.fromRgb(0xDDE3E7);
                houseBase = Color.fromRgb(0xD3C3B4);
                shopBase = Color.fromRgb(0xE0B3A6);
                civicBase = Color.fromRgb(0xB7C0DF);
                industryBase = Color.fromRgb(0xA8B1BA);
                shadowColor = Color.fromRgb(0x000000).withAlpha(0.18f);
                outlineColor = Color.fromRgb(0x5C6773);
                majorRoad = Color.fromRgb(0xDBA545);
                majorCasing = Color.fromRgb(0x8F6A2E);
                minorRoad = Color.fromRgb(0xFAFBFC);
                minorCasing = Color.fromRgb(0x94A1AC);
                routeColor = Color.fromRgb(0x2D7DD2);
                routeCasingColor = Color.fromRgb(0x1B4F8A);
                textColor = Color.fromRgb(0x25303A);
                haloText = Color.fromRgb(0xF7F9FA).withAlpha(0.92f);
                markerOutlineColor = Color.fromRgb(0xFFFFFF);
                pinColor = Color.fromRgb(0xD1495B);
                localColor = Color.fromRgb(0x1F8A80);
                remoteColor = Color.fromRgb(0x3D9970);
            }
            case DARK -> {
                landBase = Color.fromRgb(0x1D232A);
                waterBase = Color.fromRgb(0x223E54);
                forestBase = Color.fromRgb(0x2C4638);
                parkBase = Color.fromRgb(0x364F3F);
                fogBase = Color.fromRgb(0x171C22);
                houseBase = Color.fromRgb(0x6B5A50);
                shopBase = Color.fromRgb(0x7D5858);
                civicBase = Color.fromRgb(0x5A6085);
                industryBase = Color.fromRgb(0x555E67);
                shadowColor = Color.fromRgb(0x000000).withAlpha(0.45f);
                outlineColor = Color.fromRgb(0x0F1317);
                majorRoad = Color.fromRgb(0xC99743);
                majorCasing = Color.fromRgb(0x0E1216);
                minorRoad = Color.fromRgb(0xD9D5C8);
                minorCasing = Color.fromRgb(0x0E1216);
                routeColor = Color.fromRgb(0x4C9BE8);
                routeCasingColor = Color.fromRgb(0x0D2F55);
                textColor = Color.fromRgb(0xE7E3D9);
                haloText = Color.fromRgb(0x1A2027).withAlpha(0.92f);
                markerOutlineColor = Color.fromRgb(0xF2EEE4);
                pinColor = Color.fromRgb(0xE0604F);
                localColor = Color.fromRgb(0x35B39E);
                remoteColor = Color.fromRgb(0x5CB87A);
            }
            case MILITARY -> {
                landBase = Color.fromRgb(0xD2CEB5);
                waterBase = Color.fromRgb(0x9BB3AE);
                forestBase = Color.fromRgb(0x8E9A73);
                parkBase = Color.fromRgb(0xB3B896);
                fogBase = Color.fromRgb(0xC6C3AB);
                houseBase = Color.fromRgb(0xB59E7F);
                shopBase = Color.fromRgb(0xB78F73);
                civicBase = Color.fromRgb(0xA2A48E);
                industryBase = Color.fromRgb(0x8D9384);
                shadowColor = Color.fromRgb(0x000000).withAlpha(0.26f);
                outlineColor = Color.fromRgb(0x3F4132);
                majorRoad = Color.fromRgb(0xC99A4A);
                majorCasing = Color.fromRgb(0x5B4A2C);
                minorRoad = Color.fromRgb(0xF1EEDF);
                minorCasing = Color.fromRgb(0x77755F);
                routeColor = Color.fromRgb(0x3A76AB);
                routeCasingColor = Color.fromRgb(0x234663);
                textColor = Color.fromRgb(0x2D2F23);
                haloText = Color.fromRgb(0xE9E5D2).withAlpha(0.92f);
                markerOutlineColor = Color.fromRgb(0xF6F2E4);
                pinColor = Color.fromRgb(0xB4513C);
                localColor = Color.fromRgb(0x3F7F73);
                remoteColor = Color.fromRgb(0x5F7F4E);
            }
            default -> {
                landBase = Color.fromRgb(0xEDE5D0);
                waterBase = Color.fromRgb(0xA6C6D8);
                forestBase = Color.fromRgb(0xA9BE95);
                parkBase = Color.fromRgb(0xC6D3AC);
                fogBase = Color.fromRgb(0xE3DAC3);
                houseBase = Color.fromRgb(0xD8B292);
                shopBase = Color.fromRgb(0xD79C8C);
                civicBase = Color.fromRgb(0xB7A6CC);
                industryBase = Color.fromRgb(0xA6ADB0);
                shadowColor = Color.fromRgb(0x000000).withAlpha(0.22f);
                outlineColor = Color.fromRgb(0x6E6252);
                majorRoad = Color.fromRgb(0xE3B25B);
                majorCasing = Color.fromRgb(0x8A6A35);
                minorRoad = Color.fromRgb(0xF7F2E4);
                minorCasing = Color.fromRgb(0xA79C86);
                routeColor = Color.fromRgb(0x2F6FBE);
                routeCasingColor = Color.fromRgb(0x1D467A);
                textColor = Color.fromRgb(0x3A3125);
                haloText = Color.fromRgb(0xF6F0E1).withAlpha(0.92f);
                markerOutlineColor = Color.fromRgb(0xFBF6EA);
                pinColor = Color.fromRgb(0xC1493B);
                localColor = Color.fromRgb(0x1E7F72);
                remoteColor = Color.fromRgb(0x4F8A55);
            }
        }

        this.landColor = landBase;
        this.waterColor = waterBase;
        this.forestColor = forestBase;
        this.parkColor = parkBase;
        this.fogColor = fogBase;
        this.houseColor = houseBase;
        this.shopColor = shopBase;
        this.civicColor = civicBase;
        this.industryColor = industryBase;
        this.roadMajorColor = majorRoad;
        this.roadMinorColor = minorRoad;
        this.labelColor = textColor;
        this.haloColor = haloText;

        this.landFill = Paint.solid(landBase);
        this.waterFill = Paint.solid(waterBase);
        this.forestFill = Paint.solid(forestBase);
        this.parkFill = Paint.solid(parkBase);
        this.fogFill = Paint.solid(fogBase);
        this.houseFill = Paint.solid(houseBase);
        this.shopFill = Paint.solid(shopBase);
        this.civicFill = Paint.solid(civicBase);
        this.industryFill = Paint.solid(industryBase);
        this.buildingShadowFill = Paint.solid(shadowColor);
        this.buildingOutlineStroke = Paint.solid(outlineColor);
        this.roadMajorFill = Paint.solid(majorRoad);
        this.roadMajorCasingStroke = Paint.solid(majorCasing);
        this.roadMinorFill = Paint.solid(minorRoad);
        this.roadMinorCasingStroke = Paint.solid(minorCasing);
        this.routeStroke = Paint.solid(routeColor);
        this.routeCasingStroke = Paint.solid(routeCasingColor);
        this.pinFill = Paint.solid(pinColor);
        this.playerLocalFill = Paint.solid(localColor);
        this.playerRemoteFill = Paint.solid(remoteColor);
        this.markerOutlineStroke = Paint.solid(markerOutlineColor);
    }

    /**
     * Returns the shared palette for the supplied theme.
     *
     * @param theme requested map theme, or null for the classic palette
     * @return immutable palette matching the theme
     */
    static MapPalette of(MapSession.Theme theme) {
        if (theme == null) {
            return CLASSIC_PALETTE;
        }
        return switch (theme) {
            case MODERN -> MODERN_PALETTE;
            case DARK -> DARK_PALETTE;
            case MILITARY -> MILITARY_PALETTE;
            case CLASSIC -> CLASSIC_PALETTE;
            default -> CLASSIC_PALETTE;
        };
    }

    /**
     * Returns the base color used for a scene element kind.
     *
     * @param kind scene element kind, or null for the land color
     * @return color assigned to the kind in this palette
     */
    Color color(MapScene.Kind kind) {
        if (kind == null) {
            return landColor;
        }
        return switch (kind) {
            case WATER -> waterColor;
            case FOREST -> forestColor;
            case PARK -> parkColor;
            case HOUSE -> houseColor;
            case SHOP -> shopColor;
            case CIVIC -> civicColor;
            case INDUSTRY -> industryColor;
            case ROAD -> roadMinorColor;
            case HIGHWAY -> roadMajorColor;
            case FOG -> fogColor;
            default -> landColor;
        };
    }

    /**
     * Returns the prebuilt fill paint for the base land layer.
     *
     * @return solid land paint
     */
    Paint land() {
        return landFill;
    }

    /**
     * Returns the prebuilt opaque fill paint for unexplored fog areas.
     *
     * @return solid fog paint
     */
    Paint fog() {
        return fogFill;
    }

    /**
     * Returns the prebuilt fill paint for a scene element kind.
     *
     * @param kind scene element kind, or null for the land fill
     * @return solid fill paint assigned to the kind
     */
    Paint paint(MapScene.Kind kind) {
        if (kind == null) {
            return landFill;
        }
        return switch (kind) {
            case WATER -> waterFill;
            case FOREST -> forestFill;
            case PARK -> parkFill;
            case HOUSE -> houseFill;
            case SHOP -> shopFill;
            case CIVIC -> civicFill;
            case INDUSTRY -> industryFill;
            case ROAD -> roadMinorFill;
            case HIGHWAY -> roadMajorFill;
            case FOG -> fogFill;
            default -> landFill;
        };
    }

    /**
     * Returns the prebuilt paint for building drop shadows.
     *
     * @return semi-transparent shadow paint
     */
    Paint buildingShadow() {
        return buildingShadowFill;
    }

    /**
     * Returns the prebuilt stroke paint for building outlines.
     *
     * @return solid building outline paint
     */
    Paint buildingOutline() {
        return buildingOutlineStroke;
    }

    /**
     * Returns the prebuilt casing paint for a road class.
     *
     * @param major true for highways, false for local streets
     * @return solid road casing paint
     */
    Paint roadCasing(boolean major) {
        return major ? roadMajorCasingStroke : roadMinorCasingStroke;
    }

    /**
     * Returns the prebuilt fill paint for a road class.
     *
     * @param major true for highways, false for local streets
     * @return solid road fill paint
     */
    Paint road(boolean major) {
        return major ? roadMajorFill : roadMinorFill;
    }

    /**
     * Returns the prebuilt paint for the active route line.
     *
     * @return solid route paint
     */
    Paint route() {
        return routeStroke;
    }

    /**
     * Returns the prebuilt paint for the casing around the active route line.
     *
     * @return solid route casing paint
     */
    Paint routeCasing() {
        return routeCasingStroke;
    }

    /**
     * Returns the prebuilt fill paint for map pins.
     *
     * @return solid pin paint
     */
    Paint pin() {
        return pinFill;
    }

    /**
     * Returns the prebuilt fill paint for the local player marker.
     *
     * @return solid local player paint
     */
    Paint playerLocal() {
        return playerLocalFill;
    }

    /**
     * Returns the prebuilt fill paint for remote friendly player markers.
     *
     * @return solid remote player paint
     */
    Paint playerRemote() {
        return playerRemoteFill;
    }

    /**
     * Returns the prebuilt stroke paint used to outline markers.
     *
     * @return solid high-contrast marker outline paint
     */
    Paint markerOutline() {
        return markerOutlineStroke;
    }

    /**
     * Returns the text color used for map labels.
     *
     * @return label text color
     */
    Color label() {
        return labelColor;
    }

    /**
     * Returns the halo color drawn behind map labels.
     *
     * @return translucent halo text color
     */
    Color halo() {
        return haloColor;
    }
}
