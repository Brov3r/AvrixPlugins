package io.github.brov3r.bettermap.map;

import com.avrix.api.utils.FactionUtils;
import com.avrix.api.utils.SafehouseUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameWindow;
import zombie.Lua.LuaManager;
import zombie.SandboxOptions;
import zombie.characters.IsoPlayer;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.MapItem;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.scripting.objects.CharacterTrait;
import zombie.scripting.objects.ItemTag;
import zombie.scripting.objects.ResourceLocation;
import zombie.vehicles.BaseVehicle;
import zombie.worldMap.UIWorldMap;
import zombie.worldMap.network.WorldMapClient;
import zombie.worldMap.network.WorldMapSymbolNetworkInfo;
import zombie.worldMap.symbols.WorldMapSymbols;
import zombie.worldMap.symbols.WorldMapSymbolsV2;
import zombie.worldMap.symbols.WorldMapSymbolsV2.WorldMapTextSymbolV2;
import zombie.worldMap.symbols.WorldMapSymbolsV2.WorldMapTextureSymbolV2;
import zombie.worldMap.symbols.WorldMapTextSymbol;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-world reader and sharing service for the vanilla world map symbols.
 * <p>
 * All methods must be called on the game thread. The controller owns one off-screen {@link UIWorldMap}
 * bound to the singleton {@link MapItem}; it reuses the vanilla {@code ISWorldMap_instance} when the
 * vanilla map is open and otherwise creates a private Lua table with a {@code javaObject} entry.
 */
final class WorldSymbols {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldSymbols.class);
    private static final int MAX_SYMBOLS = 4096;
    private static final int MAX_NAME_LENGTH = 256;
    private static final int MAX_SHARE_TEXT_LENGTH = 45;
    private static final int MAX_SUBMITTED_SHARES = 256;
    private static final int CELL_SIZE = 256;
    private static final Set<String> TOWN_LAYERS = Set.of("text-town", "text-building", "text-place");
    private static final List<WritingTool> WRITING_TOOLS = List.of(
            new WritingTool("Pen", 0.129f, 0.129f, 0.129f),
            new WritingTool("Pencil", 0.2f, 0.2f, 0.2f),
            new WritingTool("RedPen", 0.65f, 0.054f, 0.054f),
            new WritingTool("BluePen", 0.156f, 0.188f, 0.49f),
            new WritingTool("GreenPen", 0.06f, 0.39f, 0.17f));

    private final Set<ShareKey> submittedShares = new LinkedHashSet<>();
    private MapItem worldItem;
    private UIWorldMap ui;
    private WorldMapSymbolsV2 api;
    private boolean annotationsDone;

    /**
     * Creates an empty symbol controller for one world.
     */
    WorldSymbols() {
    }

    /**
     * Takes an immutable snapshot of visible world map symbols.
     * Vanilla named points of interest on the town, building and place layers are reported as towns;
     * water and forest labels are excluded. User-defined visible text and texture symbols are reported
     * with their translated text or texture id.
     *
     * @return immutable list of visible map notes, or an empty list when symbols are unavailable
     */
    List<MapNote> snapshot() {
        if (!onGameThread()) {
            return List.of();
        }
        WorldMapSymbolsV2 symbolsApi = symbolsApi();
        if (symbolsApi == null) {
            return List.of();
        }
        initializeAnnotations(symbolsApi);
        int symbolCount = symbolsApi.getSymbolCount();
        if (symbolCount <= 0) {
            return List.of();
        }
        int limit = Math.min(symbolCount, MAX_SYMBOLS);
        List<MapNote> notes = new ArrayList<>(limit);
        for (int index = 0; index < limit; index++) {
            Object symbol = symbolsApi.getSymbolByIndex(index);
            if (symbol instanceof WorldMapTextSymbolV2 text) {
                addTextSymbol(notes, text);
            } else if (symbol instanceof WorldMapTextureSymbolV2 texture) {
                addTextureSymbol(notes, texture);
            }
        }
        return List.copyOf(notes);
    }

    /**
     * Reports whether the local player can share a personal note with the selected group.
     *
     * @param faction true to target the player's faction, false to target the player's safehouse
     * @return true when sharing to that group is currently permitted
     */
    boolean canShare(boolean faction) {
        return onGameThread() && shareTool(faction) != null;
    }

    /**
     * Shares one personal text note with the player's faction or safehouse.
     * The request is validated before the symbol is created, and the same note is never submitted twice.
     * The text is trimmed and must be 1 to 45 characters long.
     *
     * @param text note text entered by the player
     * @param point map position in world tile coordinates
     * @param faction true to target the player's faction, false to target the player's safehouse
     * @return true when the symbol was created and submitted for sharing, false otherwise
     */
    boolean share(String text, MapScene.Point point, boolean faction) {
        if (!onGameThread()) {
            return false;
        }
        String trimmed = shareText(text);
        if (trimmed == null || !validSharePoint(point)) {
            return false;
        }
        WritingTool tool = shareTool(faction);
        if (tool == null) {
            return false;
        }
        MapItem mapItem = MapItem.getSingleton();
        if (mapItem == null) {
            return false;
        }
        syncWorld(mapItem);
        ShareKey key = new ShareKey(trimmed, (float) point.x(), (float) point.y(), faction);
        if (!markSubmitted(key)) {
            return false;
        }
        try {
            WorldMapSymbols symbols = mapItem.getSymbols();
            if (symbols == null) {
                submittedShares.remove(key);
                return false;
            }
            WorldMapTextSymbol note = symbols.addTranslatedText(trimmed,
                    WorldMapSymbols.getDefaultTextLayerID(), (float) point.x(), (float) point.y(),
                    tool.red(), tool.green(), tool.blue(), 1.0f);
            if (note == null) {
                submittedShares.remove(key);
                return false;
            }
            note.setAnchor(0.5f, 0.5f);
            WorldMapSymbolNetworkInfo sharing = new WorldMapSymbolNetworkInfo();
            sharing.setAuthor(GameClient.username);
            sharing.setVisibleToFaction(faction);
            sharing.setVisibleToSafehouse(!faction);
            WorldMapClient.getInstance().sendShareSymbol(note, sharing);
            return true;
        } catch (RuntimeException exception) {
            submittedShares.remove(key);
            throw exception;
        }
    }

    private static void addTextSymbol(List<MapNote> notes, WorldMapTextSymbolV2 symbol) {
        if (!symbol.isVisible()) {
            return;
        }
        float x = symbol.getWorldX();
        float y = symbol.getWorldY();
        if (!Float.isFinite(x) || !Float.isFinite(y)) {
            return;
        }
        boolean userDefined = symbol.isUserDefined();
        if (!userDefined && !TOWN_LAYERS.contains(symbol.getLayerID())) {
            return;
        }
        String name = symbol.getTranslatedText();
        if (!validName(name)) {
            return;
        }
        notes.add(new MapNote(name, new MapScene.Point(x, y), !userDefined, symbol.isShared()));
    }

    private static void addTextureSymbol(List<MapNote> notes, WorldMapTextureSymbolV2 symbol) {
        if (!symbol.isVisible() || !symbol.isUserDefined()) {
            return;
        }
        float x = symbol.getWorldX();
        float y = symbol.getWorldY();
        if (!Float.isFinite(x) || !Float.isFinite(y)) {
            return;
        }
        String id = symbol.getSymbolID();
        if (!validName(id)) {
            return;
        }
        notes.add(new MapNote(id, new MapScene.Point(x, y), false, symbol.isShared()));
    }

    private static boolean validName(String name) {
        return name != null && !name.isBlank() && name.length() <= MAX_NAME_LENGTH;
    }

    private static String shareText(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_SHARE_TEXT_LENGTH) {
            return null;
        }
        return trimmed;
    }

    private static WritingTool shareTool(boolean faction) {
        if (!WorldPlayers.connectedClient()) {
            return null;
        }
        IsoPlayer[] players = IsoPlayer.players;
        if (players == null || players.length == 0) {
            return null;
        }
        IsoPlayer player = players[0];
        if (player == null || player.isDead()) {
            return null;
        }
        MapAccess access = WorldPlayers.access();
        if (access == null || !access.allowed() || !vanillaLightAllows(player)) {
            return null;
        }
        if (GameClient.username == null || GameClient.username.isBlank()) {
            return null;
        }
        if (faction) {
            if (FactionUtils.getForPlayer(player) == null) {
                return null;
            }
        } else if (SafehouseUtils.getForPlayer(player) == null) {
            return null;
        }
        if (player.hasTrait(CharacterTrait.ILLITERATE)) {
            return null;
        }
        return writingTool(player);
    }

    private static WritingTool writingTool(IsoPlayer player) {
        ItemContainer inventory = player.getInventory();
        if (inventory == null) {
            return null;
        }
        for (WritingTool tool : WRITING_TOOLS) {
            ItemTag tag = ItemTag.get(ResourceLocation.of(tool.item()));
            if ((tag != null && inventory.containsTagRecurse(tag))
                    || inventory.containsTypeRecurse(tool.item())) {
                return tool;
            }
        }
        return null;
    }

    private static boolean vanillaLightAllows(IsoPlayer player) {
        if (!SandboxOptions.getInstance().map.mapNeedsLight.getValue()) {
            return true;
        }
        boolean tooDark = player.tooDarkToRead();
        BaseVehicle vehicle = player.getVehicle();
        if (vehicle != null) {
            if (vehicle.hasLiveBattery()) {
                tooDark = false;
            }
            if (player.getTorchStrength() > 0.0f) {
                tooDark = false;
            }
        }
        if (Core.getInstance().getDebug()) {
            tooDark = false;
        }
        if (!tooDark) {
            return true;
        }
        if (GameClient.connection.getRole() == Roles.getDefaultForAdmin()) {
            return true;
        }
        return vehicle != null && vehicle.getBatteryCharge() > 0.0f;
    }

    private boolean markSubmitted(ShareKey key) {
        if (!submittedShares.add(key)) {
            return false;
        }
        while (submittedShares.size() > MAX_SUBMITTED_SHARES) {
            Iterator<ShareKey> iterator = submittedShares.iterator();
            if (!iterator.hasNext()) {
                break;
            }
            iterator.next();
            iterator.remove();
        }
        return true;
    }

    private static boolean validSharePoint(MapScene.Point point) {
        if (point == null || !Double.isFinite(point.x()) || !Double.isFinite(point.y())) {
            return false;
        }
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return false;
        }
        IsoMetaGrid grid = world.getMetaGrid();
        if (grid == null) {
            return false;
        }
        int minCellX = grid.getMinX();
        int minCellY = grid.getMinY();
        int maxCellX = grid.getMaxX();
        int maxCellY = grid.getMaxY();
        if (minCellX > maxCellX || minCellY > maxCellY) {
            return false;
        }
        long minX = (long) minCellX * CELL_SIZE;
        long minY = (long) minCellY * CELL_SIZE;
        long maxX = ((long) maxCellX + 1L) * CELL_SIZE;
        long maxY = ((long) maxCellY + 1L) * CELL_SIZE;
        return point.x() >= minX && point.x() < maxX && point.y() >= minY && point.y() < maxY;
    }

    private static boolean onGameThread() {
        return GameWindow.gameThread == null || Thread.currentThread() == GameWindow.gameThread;
    }

    private WorldMapSymbolsV2 symbolsApi() {
        MapItem mapItem = MapItem.getSingleton();
        if (mapItem == null) {
            clearWorld();
            return null;
        }
        syncWorld(mapItem);
        if (ui == null || ui.getSymbolsDirect() != mapItem.getSymbols()) {
            UIWorldMap reused = vanillaWorldMap(mapItem);
            ui = reused != null ? reused : createWorldMap(mapItem);
            api = null;
            annotationsDone = false;
        }
        if (ui == null) {
            return null;
        }
        if (api == null) {
            api = ui.getAPIv3().getSymbolsAPIv2();
        }
        return api;
    }

    private void syncWorld(MapItem mapItem) {
        if (worldItem != null && worldItem != mapItem) {
            clearWorld();
        }
        worldItem = mapItem;
    }

    private void clearWorld() {
        ui = null;
        api = null;
        worldItem = null;
        annotationsDone = false;
        submittedShares.clear();
    }

    private static UIWorldMap vanillaWorldMap(MapItem mapItem) {
        KahluaTable env = LuaManager.env;
        if (env == null) {
            return null;
        }
        Object instance = env.rawget("ISWorldMap_instance");
        if (!(instance instanceof KahluaTable mapTable)) {
            return null;
        }
        Object javaObject = mapTable.rawget("javaObject");
        if (!(javaObject instanceof UIWorldMap candidate)) {
            return null;
        }
        if (candidate.getSymbolsDirect() != mapItem.getSymbols()) {
            return null;
        }
        KahluaTable table = candidate.getTable();
        if (table == null || table.rawget("javaObject") != candidate) {
            return null;
        }
        return candidate;
    }

    private static UIWorldMap createWorldMap(MapItem mapItem) {
        if (LuaManager.platform == null) {
            return null;
        }
        KahluaTable table = LuaManager.platform.newTable();
        UIWorldMap created = new UIWorldMap(table);
        table.rawset("javaObject", created);
        created.getAPIv3().setMapItem(mapItem);
        return created;
    }

    private void initializeAnnotations(WorldMapSymbolsV2 symbolsApi) {
        if (annotationsDone || ui == null) {
            return;
        }
        KahluaTable table = ui.getTable();
        if (table == null || table.rawget("javaObject") != ui) {
            return;
        }
        if (!annotationsReady()) {
            return;
        }
        annotationsDone = true;
        try {
            symbolsApi.initDefaultAnnotations();
        } catch (RuntimeException exception) {
            LOGGER.error("BetterMap failed to initialize vanilla world map annotations", exception);
        }
    }

    private static boolean annotationsReady() {
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return false;
        }
        IsoMetaGrid grid = world.getMetaGrid();
        if (grid == null || !grid.wasLoaded()) {
            return false;
        }
        IsoPlayer[] players = IsoPlayer.players;
        if (players == null || players.length == 0 || players[0] == null) {
            return false;
        }
        ArrayList<String> lotDirectories = LuaManager.GlobalObject.getLotDirectories();
        return lotDirectories != null && !lotDirectories.isEmpty();
    }

    private record WritingTool(String item, float red, float green, float blue) {
    }

    private record ShareKey(String text, float x, float y, boolean faction) {
    }
}
