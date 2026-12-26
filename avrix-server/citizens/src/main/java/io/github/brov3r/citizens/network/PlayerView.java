package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import zombie.characters.IsoPlayer;
import zombie.characters.SurvivorDesc;
import zombie.characters.WornItems.BodyLocationGroup;
import zombie.characters.WornItems.BodyLocations;
import zombie.characters.WornItems.WornItem;
import zombie.characters.WornItems.WornItems;
import zombie.core.ImmutableColor;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.skinnedmodel.population.BeardStyle;
import zombie.core.skinnedmodel.population.BeardStyles;
import zombie.core.skinnedmodel.population.HairStyle;
import zombie.core.skinnedmodel.population.HairStyles;
import zombie.core.skinnedmodel.population.PopTemplateManager;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoGridSquare;
import zombie.network.PacketTypes;
import zombie.network.ServerMap;
import zombie.network.packets.EquipPacket;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.connection.ConnectedPacket;
import zombie.network.packets.service.PlayerTimeoutPacket;
import zombie.scripting.objects.ItemBodyLocation;

/**
 * Detached server-side visual and network representation of a citizen NPC.
 *
 * <p>The view owns a remote {@link IsoPlayer} that is not registered in the world or its cell.
 * It sends vanilla connected, equipment, movement, and timeout packets to a client connection
 * so the citizen is rendered without server-side world registration.</p>
 */
final class PlayerView {
    private static final String BODY_LOCATION_GROUP = "Human";
    private static final String FEMALE_TORSO = "Kate";
    private static final String MALE_TORSO = "Male";
    private static final ImmutableColor DARK_SKIN_COLOR = new ImmutableColor(0.55f, 0.35f, 0.19f);
    private static final ImmutableColor LIGHT_SKIN_COLOR = new ImmutableColor(0.95f, 0.82f, 0.52f);
    private static final ImmutableColor DEFAULT_HAIR_COLOR = new ImmutableColor(0.37f, 0.27f, 0.23f);

    private final IsoPlayer player;
    private final MovementPacket movementPacket;

    /**
     * Validates the citizen profile and creates a detached remote player with its appearance and
     * cosmetic items using the default name prefix.
     *
     * @param citizen citizen profile used to configure the visual player
     * @param id temporary online identifier assigned to the remote player
     * @throws NullPointerException if citizen is null
     * @throws IllegalArgumentException if a clothing or hand item is invalid
     * @throws IllegalStateException if the created player has no role
     */
    PlayerView(Citizen citizen, short id) {
        this(citizen, id, CitizenNames.DEFAULT_PREFIX);
    }

    /**
     * Validates the citizen profile and creates a detached remote player with its appearance,
     * cosmetic items and configured name prefix.
     *
     * @param citizen citizen profile used to configure the visual player
     * @param id temporary online identifier assigned to the remote player
     * @param prefix name prefix used for both username and display name
     * @throws NullPointerException if citizen is null
     * @throws IllegalArgumentException if a clothing or hand item is invalid
     * @throws IllegalStateException if the created player has no role
     */
    PlayerView(Citizen citizen, short id, String prefix) {
        PreparedItems items = prepareItems(citizen, false);
        SurvivorDesc descriptor = createDescriptor(citizen);
        this.player = new IsoPlayer(null, descriptor, 0, 0, 0);
        this.player.remote = true;
        if (this.player.getRole() == null) {
            descriptor.setInstance(null);
            throw new IllegalStateException("Created citizen player has no role");
        }
        this.player.setOnlineID(id);
        String formattedName = CitizenNames.format(prefix, citizen.name());
        this.player.setUsername(formattedName);
        this.player.setDisplayName(formattedName);
        this.movementPacket = new MovementPacket(this.player);
        update(citizen, 0f, citizen.angle(), citizen.gait().resolve(0f));
        try {
            applyItems(items);
        } catch (RuntimeException e) {
            this.player.setPrimaryHandItem(null);
            this.player.setSecondaryHandItem(null);
            this.player.getWornItems().clear();
            this.player.getDescriptor().setInstance(null);
            throw e;
        }
    }

    /**
     * Validates every clothing, hand, and loot item of a citizen without constructing a player.
     *
     * @param citizen citizen profile whose items are validated
     * @throws NullPointerException if citizen is null
     * @throws IllegalArgumentException if a clothing item is unknown, has no valid body location,
     *         has no visual, conflicts with another clothing item, or a hand or loot item is unknown
     *         or an animal item
     */
    static void validate(Citizen citizen) {
        prepareItems(citizen, true);
    }

    /**
     * Returns the detached player controlled by this view.
     *
     * @return detached remote player represented by this view
     */
    IsoPlayer player() {
        return this.player;
    }

    /**
     * Creates and validates cosmetic items and optionally loot items without touching a player.
     *
     * @param citizen citizen profile whose items are prepared
     * @param includeLoot whether to create ordered loot items for corpse inventory
     * @return prepared clothing, hand, and optionally loot items ready to apply
     * @throws NullPointerException if citizen is null
     * @throws IllegalArgumentException if a clothing, hand, or loot item is invalid
     */
    static PreparedItems prepareItems(Citizen citizen, boolean includeLoot) {
        Objects.requireNonNull(citizen, "citizen");
        WornItems wornItems = new WornItems(BodyLocations.getGroup(BODY_LOCATION_GROUP));
        for (String fullType : citizen.clothing()) {
            addClothingItem(fullType, wornItems);
        }
        InventoryItem handItem = citizen.hand().isEmpty() ? null : createItem(citizen.hand(), "hand");
        List<InventoryItem> lootItems = List.of();
        if (includeLoot) {
            List<InventoryItem> createdLoot = new ArrayList<>();
            for (String fullType : citizen.loot()) {
                createdLoot.add(createItem(fullType, "loot"));
            }
            lootItems = List.copyOf(createdLoot);
        }
        return new PreparedItems(List.copyOf(wornItems.getItems()), handItem, lootItems);
    }

    /**
     * Sends the initial connected and equipment packets for the citizen to one connection.
     *
     * @param connection server connection that should receive the citizen packets
     */
    void show(UdpConnection connection) {
        ConnectedPacket connectedPacket = new ConnectedPacket();
        connectedPacket.setData(this.player, false);
        connectedPacket.sendToClient(PacketTypes.PacketType.ConnectedPlayer, connection);

        EquipPacket equipPacket = new EquipPacket();
        equipPacket.setData(this.player);
        equipPacket.sendToClient(PacketTypes.PacketType.Equip, connection);
    }

    /**
     * Updates the remote player position, facing direction, movement prediction, and gait.
     *
     * @param citizen citizen profile providing the current world position and facing angle
     * @param remaining distance in world units before the next path node or corner
     * @param movementAngle movement direction in radians sent in the movement packet
     * @param gait resolved gait to encode in the movement packet
     */
    void update(Citizen citizen, float remaining, float movementAngle, Gait gait) {
        this.player.setPosition(citizen.x(), citizen.y(), citizen.z());
        this.player.realx = citizen.x();
        this.player.realy = citizen.y();
        this.player.realz = citizen.z();
        double angle = citizen.angle();
        this.player.setForwardDirection((float) Math.cos(angle), (float) Math.sin(angle));
        IsoGridSquare currentSquare = null;
        ServerMap map = ServerMap.instance;
        if (map != null) {
            int floorX = (int) Math.floor((double) citizen.x());
            int floorY = (int) Math.floor((double) citizen.y());
            currentSquare = map.getGridSquare(floorX, floorY, citizen.z());
        }
        this.player.setCurrent(currentSquare);
        this.movementPacket.update(citizen, remaining, movementAngle, gait);
    }

    /**
     * Sends the current movement update for the citizen to one connection.
     *
     * @param connection server connection that should receive the movement packet
     */
    void send(UdpConnection connection) {
        this.movementPacket.send(connection);
    }

    /**
     * Updates whether the detached player is currently performing a player actions state activity.
     *
     * <p>The cached movement packet is updated immediately so heartbeats and joins to new
     * observers preserve the client action state.</p>
     *
     * @param performingAction true while a player actions state activity is active
     */
    void setPerformingAction(boolean performingAction) {
        this.movementPacket.setPerformingAction(performingAction);
    }

    /**
     * Notifies one connection that the citizen is no longer available.
     *
     * @param connection server connection that should receive the timeout packet
     */
    void hide(UdpConnection connection) {
        PlayerTimeoutPacket timeoutPacket = new PlayerTimeoutPacket();
        timeoutPacket.setData(this.player);
        sendOrdered(connection, PacketTypes.PacketType.PlayerTimeout, timeoutPacket);
    }

    /**
     * Sends a packet using the connection's reliable ordered channel zero transport.
     *
     * <p>This keeps timeout and movement packets in the same reliable order as connected and
     * equipment packets, preventing a late packet from affecting a reassigned NPC identifier.</p>
     *
     * @param connection server connection that should receive the packet
     * @param type vanilla packet type to encode into the packet header
     * @param packet packet payload to write
     * @throws RuntimeException if encoding or sending the packet fails
     * @throws Error if a JVM error occurs while encoding or sending the packet
     */
    static void sendOrdered(UdpConnection connection, PacketTypes.PacketType type, INetworkPacket packet) {
        ByteBufferWriter writer = connection.startPacket();
        try {
            type.doPacket(writer);
            packet.write(writer);
            // doPacket and write do not call endPacket; the no-arg overload unlocks and sends
            // reliable ordered channel zero packets, matching show and vanilla player spawns.
            connection.endPacket();
        } catch (RuntimeException | Error failure) {
            connection.cancelPacket();
            throw failure;
        }
    }

    /**
     * Releases cosmetic items and descriptor references without touching world registration.
     */
    void close() {
        this.player.setPrimaryHandItem(null);
        this.player.setSecondaryHandItem(null);
        this.player.getWornItems().clear();
        this.player.getDescriptor().setInstance(null);
        this.player.setCurrent(null);
    }

    /**
     * Creates a survivor descriptor with deterministic appearance derived from the citizen
     * appearance seed.
     *
     * @param citizen citizen profile providing name, gender, and appearance inputs
     * @return configured survivor descriptor
     */
    static SurvivorDesc createDescriptor(Citizen citizen) {
        SurvivorDesc descriptor = new SurvivorDesc(false);
        descriptor.setFemale(citizen.female());
        descriptor.setTorso(citizen.female() ? FEMALE_TORSO : MALE_TORSO);
        descriptor.setForename(citizen.name());
        descriptor.setSurname("");
        int seed = citizen.appearanceSeed();
        applyAppearance(descriptor.getHumanVisual(), citizen.female(), seed);
        return descriptor;
    }

    /**
     * Applies valid default skin and hair models and colors deterministically from the seed.
     *
     * @param visual human visual of the descriptor to configure
     * @param female whether the visual uses female appearance defaults
     * @param seed nonnegative deterministic appearance seed
     */
    private static void applyAppearance(HumanVisual visual, boolean female, int seed) {
        List<String> skins;
        if (female) {
            skins = PopTemplateManager.instance.femaleSkins;
        } else {
            skins = PopTemplateManager.instance.maleSkins;
        }
        visual.setSkinTextureIndex(skins.isEmpty() ? 0 : seed % skins.size());
        visual.setSkinColor(skinColor(seed));

        String hairModel = pickHairModel(female, seed);
        ImmutableColor hairColor = pickHairColor(seed);
        visual.setHairModel(hairModel);
        visual.setHairColor(hairColor);
        visual.setNaturalHairColor(hairColor);
        if (female) {
            visual.setBeardModel(null);
            return;
        }
        visual.setBeardModel(pickBeardModel(seed));
        visual.setBeardColor(hairColor);
        visual.setNaturalBeardColor(hairColor);
    }

    /**
     * Selects a deterministic skin color within the ranges used by the game defaults.
     *
     * @param seed deterministic appearance seed
     * @return valid skin color for the seed
     */
    private static ImmutableColor skinColor(int seed) {
        return seed % 3 == 0 ? DARK_SKIN_COLOR : LIGHT_SKIN_COLOR;
    }

    /**
     * Selects a valid loaded hair style for the gender and seed.
     *
     * @param female whether to select from female hair styles
     * @param seed deterministic appearance seed
     * @return valid hair style name, or an empty string for the default bald style
     */
    private static String pickHairModel(boolean female, int seed) {
        if (HairStyles.instance == null) {
            return "";
        }
        List<HairStyle> styles;
        if (female) {
            styles = HairStyles.instance.getAllFemaleStyles();
        } else {
            styles = HairStyles.instance.getAllMaleStyles();
        }
        if (styles.isEmpty()) {
            return "";
        }
        int start = seed % styles.size();
        for (int offset = 0; offset < styles.size(); offset++) {
            HairStyle style = styles.get((start + offset) % styles.size());
            if (style.isValid()) {
                return style.getName();
            }
        }
        return "";
    }

    /**
     * Selects a valid loaded beard style for the seed.
     *
     * @param seed deterministic appearance seed
     * @return valid beard style name, or an empty string when no beard is selected
     */
    private static String pickBeardModel(int seed) {
        if (BeardStyles.instance == null) {
            return "";
        }
        List<BeardStyle> styles = BeardStyles.instance.getAllStyles();
        if (styles.isEmpty()) {
            return "";
        }
        int start = seed % styles.size();
        for (int offset = 0; offset < styles.size(); offset++) {
            BeardStyle style = styles.get((start + offset) % styles.size());
            if (style.isValid()) {
                return style.getName();
            }
        }
        return "";
    }

    /**
     * Selects a deterministic hair color from the game's common hair colors.
     *
     * @param seed deterministic appearance seed
     * @return hair color for the seed, or a default color when no common colors are loaded
     */
    private static ImmutableColor pickHairColor(int seed) {
        List<ImmutableColor> colors = SurvivorDesc.HairCommonColors;
        if (colors == null || colors.isEmpty()) {
            return DEFAULT_HAIR_COLOR;
        }
        return colors.get(seed % colors.size());
    }

    /**
     * Creates and adds one cosmetic clothing item to the supplied worn items.
     *
     * @param fullType full item type of the clothing item
     * @param wornItems target worn items collection
     * @throws IllegalArgumentException if the item is invalid or conflicts with another item
     */
    private static void addClothingItem(String fullType, WornItems wornItems) {
        InventoryItem item = InventoryItemFactory.CreateItem(fullType);
        if (item == null) {
            throw new IllegalArgumentException("Unknown clothing item: " + fullType);
        }
        ItemBodyLocation location = item.getBodyLocation();
        if (location == null) {
            location = item.canBeEquipped();
        }
        if (location == null) {
            throw new IllegalArgumentException("Clothing item has no equip location: " + fullType);
        }
        BodyLocationGroup group = wornItems.getBodyLocationGroup();
        if (group.getLocation(location) == null) {
            throw new IllegalArgumentException(
                    "Clothing item uses unsupported body location " + location + ": " + fullType);
        }
        if (item.getVisual() == null) {
            throw new IllegalArgumentException("Clothing item has no visual: " + fullType);
        }
        requireNoConflict(fullType, location, wornItems, group);
        wornItems.setItem(location, item);
    }

    /**
     * Rejects clothing items that conflict with already worn items.
     *
     * @param fullType full item type being checked
     * @param location body location of the item being checked
     * @param wornItems currently worn items
     * @param group body location group of the worn items
     * @throws IllegalArgumentException if the location or an exclusive location is already occupied
     */
    private static void requireNoConflict(String fullType, ItemBodyLocation location,
                                          WornItems wornItems, BodyLocationGroup group) {
        if (!group.isMultiItem(location) && wornItems.getItem(location) != null) {
            throw new IllegalArgumentException(
                    "Clothing item conflicts at body location " + location + ": " + fullType);
        }
        for (int index = 0; index < wornItems.size(); index++) {
            ItemBodyLocation existing = wornItems.get(index).getLocation();
            if (group.isExclusive(location, existing)) {
                throw new IllegalArgumentException(
                        "Clothing item conflicts with exclusive location " + existing + ": " + fullType);
            }
        }
    }

    /**
     * Creates and validates one hand or loot item.
     *
     * @param fullType full item type to create
     * @param role item role used in validation messages, such as hand or loot
     * @return created inventory item that is not an animal item
     * @throws IllegalArgumentException if the item type is unknown or resolves to an animal item
     *         that cannot be used as a citizen item
     */
    private static InventoryItem createItem(String fullType, String role) {
        InventoryItem item = InventoryItemFactory.CreateItem(fullType);
        if (item == null) {
            throw new IllegalArgumentException("Unknown " + role + " item: " + fullType);
        }
        if (item instanceof AnimalInventoryItem) {
            throw new IllegalArgumentException(
                    "Animal inventory items cannot be used as citizen " + role + " items: " + fullType);
        }
        return item;
    }

    /**
     * Applies prepared cosmetic clothing and hand items to the detached player.
     *
     * @param items validated clothing and hand items to equip
     */
    private void applyItems(PreparedItems items) {
        WornItems wornItems = this.player.getWornItems();
        for (WornItem wornItem : items.clothing()) {
            wornItems.setItem(wornItem.getLocation(), wornItem.getItem());
        }
        if (items.hand() != null) {
            this.player.setPrimaryHandItem(items.hand());
            if (items.hand() instanceof HandWeapon weapon && weapon.isTwoHandWeapon()) {
                this.player.setSecondaryHandItem(weapon);
            }
        }
    }

    /**
     * Validated cosmetic and loot items prepared before player or corpse construction.
     *
     * @param clothing clothing items with their resolved body locations
     * @param hand cosmetic item to hold in the primary hand, or null when empty
     * @param loot additional loot items to place in a corpse inventory
     */
    record PreparedItems(List<WornItem> clothing, InventoryItem hand, List<InventoryItem> loot) {
    }
}
