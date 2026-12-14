package com.avrix.api.permissions;

import com.avrix.api.config.ConfigManager;
import com.avrix.api.permissions.DatabasePermissionsHelper.ExpiryResult;
import com.avrix.api.permissions.DatabasePermissionsHelper.RoleAccount;
import com.avrix.api.permissions.PermissionEvents.Persistence;
import com.avrix.api.permissions.PermissionEvents.Reason;
import com.avrix.api.permissions.PermissionEvents.Source;
import com.avrix.api.scheduler.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.loader.HeaderMode;
import org.spongepowered.configurate.objectmapping.ObjectMapper;
import org.spongepowered.configurate.util.NamingSchemes;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Color;
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.ServerWorldDatabase;
import zombie.network.chat.ChatServer;
import zombie.network.packets.INetworkPacket;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Thread-safe central domain service managing role lifecycles, SQLite persistence,
 * declarative {@code permissions.yml} configuration loading,
 * SteamID64 identity mapping, and fine-grained authorization evaluations.
 * <p>
 * Automatic expiry runs on the server tick so role changes, chat notifications, and events
 * run on the game thread.
 */
public final class PermissionsManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(PermissionsManager.class);

    private static final String PERMISSIONS_FILE = "permissions.yml";

    private static final Map<String, String> CONFIGURED_USER_GROUPS = new ConcurrentHashMap<>();
    private static final Map<String, String> CONFIGURED_USER_PREFIXES = new ConcurrentHashMap<>();
    private static final Map<String, String> CONFIGURED_USER_SUFFIXES = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, PlayerPermission>> CUSTOM_PLAYER_PERMISSIONS =
            new ConcurrentHashMap<>();
    private static final Map<String, Map<String, PlayerPermission>> YAML_PLAYER_PERMISSIONS = new HashMap<>();
    private static final Set<String> YAML_CREATED_ROLES = ConcurrentHashMap.newKeySet();
    private static final Set<String> PENDING_ROLE_SAVES = new HashSet<>();
    private static final Map<String, TemporaryRoleEntry> TEMPORARY_USER_ROLES = new ConcurrentHashMap<>();
    private static final AtomicBoolean STARTUP_CONFIG_LOADED = new AtomicBoolean();
    private static final Duration EXPIRY_INTERVAL = Duration.ofSeconds(15);
    private static volatile Connection worldConnection;
    private static Object expiryOwner;

    private PermissionsManager() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Cancels this world's expiry task and releases its permissions state and database connection.
     */
    public static synchronized void shutdown() {
        if (expiryOwner != null) {
            Scheduler.get().cancelAll(expiryOwner);
            expiryOwner = null;
        }
        worldConnection = null;
        CUSTOM_PLAYER_PERMISSIONS.clear();
        synchronized (YAML_PLAYER_PERMISSIONS) {
            YAML_PLAYER_PERMISSIONS.clear();
        }
        CONFIGURED_USER_GROUPS.clear();
        CONFIGURED_USER_PREFIXES.clear();
        CONFIGURED_USER_SUFFIXES.clear();
        TEMPORARY_USER_ROLES.clear();
        YAML_CREATED_ROLES.clear();
        PENDING_ROLE_SAVES.clear();
        STARTUP_CONFIG_LOADED.set(false);
        RoleDefinitionEvents.reset();
        DatabasePermissionsHelper.closeConnection();
    }

    /**
     * Periodic scanner across all active cached permissions.
     */
    public static synchronized void checkAllExpiredPermissions() {
        CUSTOM_PLAYER_PERMISSIONS.forEach((user, nodes) ->
                nodes.keySet().forEach(node -> expirePermissionNode(user, node)));
        Map<String, Map<String, PlayerPermission>> yaml;
        synchronized (YAML_PLAYER_PERMISSIONS) {
            yaml = new HashMap<>(YAML_PLAYER_PERMISSIONS);
        }
        yaml.forEach((user, nodes) -> nodes.forEach((node, permission) -> {
            if (permission.isExpired() && nodes.remove(node, permission)
                    && !CUSTOM_PLAYER_PERMISSIONS.getOrDefault(user, Map.of()).containsKey(node)) {
                notifyPlayerExpired(user, node);
                PermissionEvents.publishRevocation(user, node, permission, Source.YAML, Reason.EXPIRED,
                        Persistence.RUNTIME_ONLY);
            }
        }));
    }

    /**
     * Assigns a temporary role with a duration (e.g. 7 DAYS).
     *
     * @param identifier   player username or SteamID64
     * @param roleName     temporary role name
     * @param duration     duration value
     * @param unit         duration unit
     * @param fallbackRole role restored after expiration
     * @return {@code true} if the role was assigned
     */
    public static boolean assignTemporaryRole(
            String identifier, String roleName, long duration, TimeUnit unit, String fallbackRole) {
        if (duration <= 0 || unit == null) {
            return false;
        }
        return assignTemporaryRole(
                identifier, roleName, Instant.now().plusMillis(unit.toMillis(duration)), fallbackRole);
    }

    /**
     * Assigns a temporary role expiring at a specific timestamp.
     *
     * @param identifier   player username or SteamID64
     * @param roleName     temporary role name
     * @param expiration   expiration instant
     * @param fallbackRole role restored after expiration
     * @return {@code true} if the role was assigned
     */
    public static synchronized boolean assignTemporaryRole(
            String identifier, String roleName, Instant expiration, String fallbackRole) {
        if (identifier == null || identifier.isBlank() || roleName == null || roleName.isBlank()
                || expiration == null || !expiration.isAfter(Instant.now())) {
            return false;
        }

        Role role = findRole(roleName);
        Role fallback = findRole(fallbackRole == null || fallbackRole.isBlank() ? "user" : fallbackRole);
        return GameServer.server && role != null && fallback != null
                && assignAccountRole(findOnlinePlayer(identifier), null, identifier, role,
                        new TemporaryRoleEntry(role.getName(), expiration, fallback.getName()));
    }

    /**
     * Periodic check to evict expired roles and revert players back to fallback role.
     */
    public static synchronized void checkAllExpiredRoles() {
        for (String identifier : new ArrayList<>(TEMPORARY_USER_ROLES.keySet())) {
            expireTemporaryRole(identifier);
        }
    }

    /**
     * Runs an expiry pass on the calling thread. Server callers must use the game thread.
     */
    public static synchronized void processPendingExpiryTasks() {
        checkAllExpiredPermissions();
        checkAllExpiredRoles();
    }

    private static synchronized void runScheduledExpiry(Object owner) {
        if (expiryOwner == owner) {
            processPendingExpiryTasks();
        }
    }

    /**
     * Expires a single temporary permission node and persists the revocation.
     *
     * @param userKey normalized user identifier
     * @param nodeKey normalized permission node
     */
    private static void expirePermissionNode(String userKey, String nodeKey) {
        Map<String, PlayerPermission> nodes = CUSTOM_PLAYER_PERMISSIONS.get(userKey);
        if (nodes == null) {
            return;
        }
        PlayerPermission permission = nodes.get(nodeKey);
        if (permission == null || !permission.isExpired()) {
            return;
        }

        Connection conn = getDatabaseConnection();
        if (conn != null && !DatabasePermissionsHelper.deletePlayerPermission(conn, userKey, nodeKey)) {
            LOGGER.error("Failed to delete expired permission '{}' for user '{}' from SQLite; retrying later",
                    nodeKey, userKey);
            return;
        }

        if (!nodes.remove(nodeKey, permission)) {
            return;
        }
        if (nodes.isEmpty()) {
            CUSTOM_PLAYER_PERMISSIONS.remove(userKey, nodes);
        }

        if (!yamlPermissionsFor(userKey).containsKey(nodeKey)) {
            notifyPlayerExpired(userKey, nodeKey);
            PermissionEvents.publishRevocation(userKey, nodeKey, permission, Source.EXPIRY, Reason.EXPIRED,
                    PermissionEvents.persistence(conn));
        }
        LOGGER.debug("Temporary permission '{}' expired and was evicted for user '{}'", nodeKey, userKey);
    }

    /**
     * Expires a single temporary role and restores its fallback role.
     *
     * @param identifier normalized user identifier
     */
    private static void expireTemporaryRole(String identifier) {
        TemporaryRoleEntry tempRole = TEMPORARY_USER_ROLES.get(identifier);
        if (tempRole == null || !tempRole.isExpired()) {
            return;
        }
        IsoPlayer player = findOnlinePlayer(identifier);
        Role current = player != null ? player.getRole() : null;
        boolean stillApplied = current == null || tempRole.roleName().equalsIgnoreCase(current.getName());
        Role fallback = findRole(tempRole.fallbackRole());
        Connection conn = getDatabaseConnection();
        if (conn == null && stillApplied && fallback == null) {
            LOGGER.warn("Cannot expire temporary role for '{}': fallback '{}' is unavailable",
                    identifier, tempRole.fallbackRole());
            return;
        }
        ExpiryResult result = conn != null
                ? DatabasePermissionsHelper.expireTemporaryRole(conn, identifier, tempRole)
                : stillApplied && player != null ? ExpiryResult.REVERTED : ExpiryResult.STALE;
        if (result == ExpiryResult.RETRY || !TEMPORARY_USER_ROLES.remove(identifier, tempRole)) {
            return;
        }
        if (result == ExpiryResult.REVERTED && stillApplied && player != null && fallback != null) {
            String groupName = configuredGroup(CONFIGURED_USER_GROUPS, player.getUsername(), getSteamID(player));
            Role group = findRole(groupName);
            Role next = group != null ? group : fallback;
            updateLiveRole(player, connectionFor(player), next, group == null,
                    new Assignment(Source.EXPIRY, Reason.EXPIRED, identifier, tempRole,
                            group == null ? PermissionEvents.persistence(conn) : Persistence.RUNTIME_ONLY));
            notifyRoleExpired(identifier, tempRole.roleName(), next.getName());
        }
    }

    private static void notifyRoleExpired(String identifier, String oldRole, String newRole) {
        if (!GameServer.server || GameServer.Players == null) {
            return;
        }

        for (int i = 0; i < GameServer.Players.size(); i++) {
            IsoPlayer p = GameServer.Players.get(i);
            if (p != null && (identifier.equalsIgnoreCase(p.getUsername()) || identifier.equals(getSteamID(p)))) {
                UdpConnection conn = connectionFor(p);
                if (conn != null && ChatServer.isInited()) {
                    ChatServer.getInstance().sendMessageToServerChat(
                            conn,
                            String.format("Your temporary role '%s' has expired. You are now '%s'.", oldRole, newRole)
                    );
                }
                break;
            }
        }
    }

    /**
     * Loads or creates the {@code permissions.yml} configuration from the default plugin directory.
     * If the configuration file does not exist, a template structure will be created automatically.
     *
     * @return {@code true} if the configuration was loaded successfully
     */
    public static synchronized boolean loadPermissionsConfig() {
        return loadPermissionsConfig(defaultPermissionsPath());
    }

    /**
     * Loads {@code permissions.yml} once during server startup.
     * <p>
     * The {@code Roles.init()} mixin may run more than once on a fresh database. This method guards against
     * applying the same declarative file repeatedly while still allowing {@link #loadPermissionsConfig()}
     * to be used for explicit runtime reloads.
     *
     * @return {@code true} if the startup configuration was loaded or had already been loaded;
     *         {@code false} if the server database is not ready or loading failed
     */
    public static synchronized boolean loadStartupPermissionsConfig() {
        if (GameServer.server && worldConnection == null) {
            return false;
        }
        if (!STARTUP_CONFIG_LOADED.compareAndSet(false, true)) {
            return true;
        }
        boolean loaded = loadPermissionsConfig(defaultPermissionsPath(), Reason.CONFIG_LOADED);
        if (!loaded) {
            STARTUP_CONFIG_LOADED.set(false);
        }
        return loaded;
    }

    /**
     * Resolves the default permissions file path.
     *
     * @return normalized path to {@code plugins/avrix-api/permissions.yml}
     */
    private static Path defaultPermissionsPath() {
        return ConfigManager.resolvePath("avrix-api", PERMISSIONS_FILE);
    }

    /**
     * Loads or creates the {@code permissions.yml} configuration from the specified target path.
     *
     * @param configPath absolute or relative path to the permissions.yml file
     * @return {@code true} if the file was loaded and applied successfully
     * @throws NullPointerException if {@code configPath} is null
     */
    public static synchronized boolean loadPermissionsConfig(Path configPath) {
        return loadPermissionsConfig(configPath, Reason.CONFIG_RELOADED);
    }

    private static boolean loadPermissionsConfig(Path configPath, Reason reason) {
        Objects.requireNonNull(configPath, "configPath cannot be null");
        try {
            if (Files.notExists(configPath)) {
                Path parent = configPath.getParent();
                if (parent != null && Files.notExists(parent)) {
                    Files.createDirectories(parent);
                }
                writeDefaultPermissionsFile(configPath);
                LOGGER.debug("Generated default permissions configuration at: {}", configPath);
            }

            YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                    .path(configPath)
                    .nodeStyle(NodeStyle.BLOCK)
                    .headerMode(HeaderMode.PRESERVE)
                    .defaultOptions(opts -> opts
                            .shouldCopyDefaults(true)
                            .serializers(b -> b.registerAnnotatedObjects(
                                    ObjectMapper.factoryBuilder().defaultNamingScheme(NamingSchemes.PASSTHROUGH).build()
                            ))
                    )
                    .build();

            CommentedConfigurationNode rootNode = loader.load();
            PermissionsConfig config = rootNode.get(PermissionsConfig.class);

            if (config != null) {
                return RoleDefinitionEvents.observe(Source.YAML, reason,
                        definitionPersistence(), null, () -> {
                            applyConfig(config, reason);
                            LOGGER.debug("Successfully loaded permissions configuration from: {}", configPath);
                            return true;
                        });
            }
            LOGGER.warn("Permissions configuration at '{}' did not contain a valid root model", configPath);
            return false;
        } catch (Exception e) {
            LOGGER.error("Failed to load permissions configuration from: {}", configPath, e);
            return false;
        }
    }

    /**
     * Applies loaded configuration data by registering or updating roles and assigning user permissions.
     * Overwrites vanilla default configurations if specified in YAML (YAML is authoritative).
     *
     * @param config the parsed permissions configuration
     * @param reason whether the configuration is loaded at startup or reloaded
     */
    private static void applyConfig(PermissionsConfig config, Reason reason) {
        if (config == null) {
            LOGGER.warn("Attempted to apply null permissions configuration");
            return;
        }

        int groupCount = config.groups() != null ? config.groups().size() : 0;
        int userCount = config.users() != null ? config.users().size() : 0;
        LOGGER.info("Applying permissions.yml configuration (Groups: {}, Users: {})...", groupCount, userCount);

        Connection database = getDatabaseConnection();
        if (database != null) {
            try {
                Set<String> persisted = DatabasePermissionsHelper.loadYamlRoleNames(database);
                YAML_CREATED_ROLES.removeIf(name -> {
                    Role role = findRole(name);
                    return !persisted.contains(name) && (role == null || role.getId() > 0);
                });
                YAML_CREATED_ROLES.addAll(persisted);
            } catch (SQLException ex) {
                throw new IllegalStateException("Could not load YAML role ownership", ex);
            }
        }
        Map<IsoPlayer, ChatRole> previousChatMembership = new LinkedHashMap<>();
        if (GameServer.server && GameServer.Players != null) {
            for (IsoPlayer player : GameServer.Players) {
                if (player != null) {
                    previousChatMembership.put(player,
                            new ChatRole(player.getRole(), hasCapability(player, Capability.AdminChat)));
                }
            }
        }

        Set<String> configuredRoleNames = config.groups() == null
                ? Set.of()
                : config.groups().keySet().stream()
                .filter(Objects::nonNull)
                .map(PermissionsManager::normalizeIdentifier)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toCollection(HashSet::new));
        for (String name : List.copyOf(YAML_CREATED_ROLES)) {
            if (configuredRoleNames.contains(name)) {
                continue;
            }
            if (findRole(name) != null && !deleteRole(name, "permissions.yml")) {
                throw new IllegalStateException("Could not remove YAML role " + name);
            }
            YAML_CREATED_ROLES.remove(name);
        }

        List<Role> allRoles = Roles.getRoles();
        List<ExtendedRole> changedRoles = new ArrayList<>();

        if (config.groups() != null) {
            for (Map.Entry<String, RoleConfig> entry : config.groups().entrySet()) {
                String roleName = entry.getKey() != null ? entry.getKey().strip() : "";
                if (roleName.isEmpty()) {
                    continue;
                }

                RoleConfig rCfg = entry.getValue();
                if (rCfg == null) {
                    continue;
                }

                // Find existing role index by case-insensitive name
                int existingIndex = -1;
                Role existingRole = null;
                if (allRoles != null) {
                    for (int i = 0; i < allRoles.size(); i++) {
                        Role r = allRoles.get(i);
                        if (r != null && r.getName() != null && roleName.equalsIgnoreCase(r.getName().strip())) {
                            existingIndex = i;
                            existingRole = r;
                            break;
                        }
                    }
                }

                ExtendedRole extendedRole;
                RoleDefinition previous = existingRole instanceof ExtendedRole er ? RoleDefinition.of(er) : null;

                if (existingRole instanceof ExtendedRole er) {
                    extendedRole = er;
                    extendedRole.clearPermissions();
                    extendedRole.clearParents();
                    extendedRole.clearMetadata();
                    extendedRole.cleanCapability();
                    extendedRole.setDescription(rCfg.description() != null ? rCfg.description() : "");
                    extendedRole.setColor(parseColor(rCfg.color()));
                } else {
                    extendedRole = new ExtendedRole(roleName, rCfg.description(), parseColor(rCfg.color()));

                    if (existingRole != null) {
                        extendedRole.setId(existingRole.getId());
                        extendedRole.setPosition(existingRole.getPosition());
                        syncRolesStaticField(existingRole, extendedRole);
                    } else {
                        YAML_CREATED_ROLES.add(normalizeIdentifier(roleName));
                        extendedRole.setPosition(allRoles == null || allRoles.isEmpty()
                                ? 0 : allRoles.getLast().getPosition() + 1);
                    }

                    if (allRoles != null) {
                        if (existingIndex != -1) {
                            allRoles.set(existingIndex, extendedRole);
                        } else {
                            allRoles.add(extendedRole);
                        }
                    }
                }

                if (isImmutableRole(roleName)) {
                    extendedRole.setReadOnly();
                }

                extendedRole.setPrefix(rCfg.prefix());
                extendedRole.setSuffix(rCfg.suffix());

                boolean bannedRole = "banned".equalsIgnoreCase(roleName);

                // Guaranteed LoginOnServer capability for all non-banned roles
                if (!bannedRole) {
                    extendedRole.addCapability(Capability.LoginOnServer);
                }

                // Capabilities mapping
                if (rCfg.capabilities() != null) {
                    for (String capName : rCfg.capabilities()) {
                        if (capName == null || capName.isBlank()) {
                            continue;
                        }
                        if ("*".equals(capName.strip())) {
                            for (Capability c : Capability.values()) {
                                if (c != null && c != Capability.None
                                        && !(bannedRole && c == Capability.LoginOnServer)) {
                                    extendedRole.addCapability(c);
                                }
                            }
                        } else {
                            Capability cap = findStandardCapability(capName.strip());
                            if (cap == null || cap == Capability.None) {
                                LOGGER.warn("Unknown capability '{}' specified for role '{}'", capName, roleName);
                            } else if (bannedRole && cap == Capability.LoginOnServer) {
                                LOGGER.warn("Ignoring LoginOnServer capability for banned role '{}'", roleName);
                            } else {
                                extendedRole.addCapability(cap);
                            }
                        }
                    }
                }

                // Custom permissions mapping
                if (rCfg.permissions() != null) {
                    for (String perm : rCfg.permissions()) {
                        if (perm != null && !perm.isBlank()) {
                            extendedRole.addPermission(perm);
                        }
                    }
                }

                // Parent inheritance mapping
                if (rCfg.parents() != null) {
                    for (String parent : rCfg.parents()) {
                        if (parent != null && !parent.isBlank()) {
                            extendedRole.addParent(parent);
                        }
                    }
                }

                // Custom metadata mapping
                if (rCfg.metadata() != null) {
                    rCfg.metadata().forEach(extendedRole::setMeta);
                }

                LOGGER.debug(
                        "Configured role '{}' [ID: {}, Pos: {}] -> Prefix: '{}', Suffix: '{}', Caps: {}, "
                                + "Perms: {}, Parents: {}",
                        roleName,
                        extendedRole.getId(),
                        extendedRole.getPosition(),
                        extendedRole.getPrefix(),
                        extendedRole.getSuffix(),
                        extendedRole.getCapabilities() != null ? extendedRole.getCapabilities().size() : 0,
                        extendedRole.getPermissions().size(),
                        extendedRole.getParents().isEmpty() ? "[]" : extendedRole.getParents()
                );

                String key = normalizeIdentifier(roleName);
                if (extendedRole.getId() <= 0 || !RoleDefinition.of(extendedRole).equals(previous)
                        || PENDING_ROLE_SAVES.contains(key)) {
                    changedRoles.add(extendedRole);
                }
            }
        }

        // Sort roles list by position if present
        if (allRoles != null && allRoles.size() > 1) {
            allRoles.sort(Comparator.comparingInt(Role::getPosition));
        }

        persistConfiguredRoles(changedRoles);

        Map<String, String> previousGroups = new HashMap<>(CONFIGURED_USER_GROUPS);
        CONFIGURED_USER_GROUPS.clear();
        CONFIGURED_USER_PREFIXES.clear();
        CONFIGURED_USER_SUFFIXES.clear();
        Map<String, Map<String, PlayerPermission>> desiredPermissions = new HashMap<>();

        // Collect declarative user mappings from YAML configuration
        if (config.users() != null) {
            for (Map.Entry<String, UserPermissionConfig> entry : config.users().entrySet()) {
                String rawIdentifier = entry.getKey();
                if (rawIdentifier == null || rawIdentifier.isBlank()) {
                    continue;
                }

                String identifier = normalizeIdentifier(rawIdentifier);
                UserPermissionConfig uCfg = entry.getValue();
                if (uCfg == null) {
                    continue;
                }

                // Cache configured group in memory ONLY. Never create stub DB accounts!
                if (uCfg.group() != null && !uCfg.group().isBlank()) {
                    String grp = uCfg.group().strip();
                    CONFIGURED_USER_GROUPS.put(identifier, grp);
                    LOGGER.debug("Mapped user '{}' -> Configured Group: '{}'", rawIdentifier, grp);
                }
                if (!uCfg.prefix().isBlank()) {
                    CONFIGURED_USER_PREFIXES.put(identifier, uCfg.prefix());
                }
                if (!uCfg.suffix().isBlank()) {
                    CONFIGURED_USER_SUFFIXES.put(identifier, uCfg.suffix());
                }

                if (uCfg.permissions() != null) {
                    for (String perm : uCfg.permissions()) {
                        if (perm != null && !perm.isBlank()) {
                            String node = perm.strip().toLowerCase(Locale.ROOT);
                            desiredPermissions.computeIfAbsent(identifier, _ -> new LinkedHashMap<>())
                                    .put(node, PlayerPermission.permanent(node));
                        }
                    }
                }

                if (uCfg.temporaryPermissions() != null) {
                    for (Map.Entry<String, String> tempEntry : uCfg.temporaryPermissions().entrySet()) {
                        if (tempEntry.getKey() == null || tempEntry.getValue() == null) {
                            continue;
                        }
                        try {
                            Instant expireAt = Instant.parse(tempEntry.getValue().strip());
                            if (!expireAt.isAfter(Instant.now())) {
                                continue;
                            }
                            String node = tempEntry.getKey().strip().toLowerCase(Locale.ROOT);
                            desiredPermissions.computeIfAbsent(identifier, _ -> new LinkedHashMap<>())
                                    .put(node, PlayerPermission.temporary(node, expireAt));
                        } catch (Exception _) {
                            LOGGER.warn("Invalid ISO-8601 timestamp '{}' for permission '{}' on user '{}'",
                                    tempEntry.getValue(), tempEntry.getKey(), identifier);
                        }
                    }
                }
            }
        }

        replaceYamlPermissions(desiredPermissions, reason);
        previousChatMembership.forEach((player, hadChat) ->
                reconcileConfiguredGroup(player, previousGroups, hadChat, reason));

        LOGGER.info("Successfully loaded and registered all permissions and role models.");
    }

    private static void replaceYamlPermissions(Map<String, Map<String, PlayerPermission>> desired, Reason reason) {
        Map<String, Map<String, PlayerPermission>> next = new HashMap<>();
        desired.forEach((user, nodes) -> next.put(user, new ConcurrentHashMap<>(nodes)));
        Map<String, Map<String, PlayerPermission>> previous;
        synchronized (YAML_PLAYER_PERMISSIONS) {
            previous = new HashMap<>(YAML_PLAYER_PERMISSIONS);
            YAML_PLAYER_PERMISSIONS.clear();
            YAML_PLAYER_PERMISSIONS.putAll(next);
        }
        previous.forEach((user, nodes) -> nodes.forEach((node, old) -> {
            if (!next.getOrDefault(user, Map.of()).containsKey(node)
                    && !isActive(CUSTOM_PLAYER_PERMISSIONS.get(user), node)) {
                PermissionEvents.publishRevocation(user, node, old, Source.YAML, reason, Persistence.RUNTIME_ONLY);
            }
        }));
        next.forEach((user, nodes) -> nodes.forEach((node, permission) -> {
            PlayerPermission old = previous.getOrDefault(user, Map.of()).get(node);
            if (!permission.equals(old)
                    && !isActive(CUSTOM_PLAYER_PERMISSIONS.get(user), node)) {
                PermissionEvents.publishGrant(user, node, old, permission, Source.YAML, reason,
                        Persistence.RUNTIME_ONLY);
            }
        }));
    }

    private static Map<String, PlayerPermission> yamlPermissionsFor(String userKey) {
        synchronized (YAML_PLAYER_PERMISSIONS) {
            return YAML_PLAYER_PERMISSIONS.getOrDefault(userKey, Map.of());
        }
    }

    private static void reconcileConfiguredGroup(IsoPlayer player, Map<String, String> previousGroups,
                                                  ChatRole previousChat, Reason reason) {
        String username = player.getUsername();
        String steamId = getSteamID(player);
        Role current = player.getRole();
        boolean hadChat = current == previousChat.role()
                ? previousChat.hadChat() : hasCapability(current, Capability.AdminChat);
        Role desired = current != null ? findRole(current.getName()) : null;
        if (temporaryRole(username, steamId) == null) {
            Role configured = findRole(configuredGroup(CONFIGURED_USER_GROUPS, username, steamId));
            String previous = configuredGroup(previousGroups, username, steamId);
            if (configured != null) {
                desired = configured;
            } else if (current != null && current.getName().equalsIgnoreCase(previous)
                    && ServerWorldDatabase.instance != null && username != null) {
                desired = ServerWorldDatabase.instance.getUserRoleNameByUsername(username);
            }
        }
        if (desired != null && desired != current) {
            updateLiveRole(player, connectionFor(player), desired, false, hadChat,
                    new Assignment(Source.YAML, reason, username != null ? username : steamId, null,
                            Persistence.RUNTIME_ONLY));
        } else {
            synchronizeAdminChat(player, hadChat, current);
        }
    }

    private record ChatRole(Role role, boolean hadChat) {
    }

    private record RoleDefinition(String description, Color color, boolean readOnly, String prefix, String suffix,
                                  Set<Capability> capabilities, Set<String> permissions, List<String> parents,
                                  Map<String, String> metadata) {
        private static RoleDefinition of(ExtendedRole role) {
            return new RoleDefinition(role.getDescription(), role.getColor(), role.isReadOnly(), role.getPrefix(),
                    role.getSuffix(), Set.copyOf(role.getCapabilities()), role.getPermissions(),
                    role.parentsInDefinitionOrder(),
                    role.getMetadata());
        }
    }

    /**
     * Checks whether the role is a permanent immutable root role.
     *
     * @param roleName role name
     * @return {@code true} for immutable system roles
     */
    public static boolean isImmutableRole(String roleName) {
        if (roleName == null || roleName.isBlank()) {
            return false;
        }
        String name = roleName.strip().toLowerCase(Locale.ROOT);
        return "user".equals(name) || "banned".equals(name);
    }

    /**
     * Ensures a connecting player receives their YAML-configured group if defined.
     *
     * @param player     connecting player
     * @param connection the client UDP connection
     */
    public static synchronized void syncPlayerLoginRole(IsoPlayer player, UdpConnection connection) {
        if (player == null && connection == null) {
            return;
        }

        String rawUsername = (player != null && player.getUsername() != null && !player.getUsername().isBlank())
                ? player.getUsername().strip()
                : (connection != null && connection.getUserName() != null && !connection.getUserName().isBlank()
                ? connection.getUserName().strip()
                : "");

        long steamId = connection != null ? connection.getSteamId() : (player != null ? player.getSteamID() : 0L);
        String steamIdStr = steamId != 0L ? Long.toUnsignedString(steamId) : null;
        String targetGroup = configuredGroup(CONFIGURED_USER_GROUPS, rawUsername, steamIdStr);

        if (targetGroup == null || targetGroup.isBlank()) {
            return;
        }

        Role role = findRole(targetGroup);
        if (role == null) {
            LOGGER.warn(
                    "Configured role '{}' for user '{}' not found in registered roles registry",
                    targetGroup, rawUsername);
            return;
        }

        try {
            if (temporaryRole(rawUsername, steamIdStr) == null) {
                updateLiveRole(player, connection, role, false,
                        new Assignment(Source.YAML, Reason.LOGIN, rawUsername.isBlank() ? steamIdStr : rawUsername,
                                null, Persistence.RUNTIME_ONLY));
            }
        } catch (RuntimeException ex) {
            LOGGER.error("Failed to synchronize login role for user '{}'", rawUsername, ex);
        }
    }

    /**
     * Generates the default starter {@code permissions.yml} content on initial startup.
     *
     * @param path destination path on disk
     * @throws IOException if writing fails
     */
    private static void writeDefaultPermissionsFile(Path path) throws IOException {
        String defaultYaml = """
                # =========================================================================
                # Avrix Permissions & Roles Configuration File
                # =========================================================================
                #
                # FORMAT GUIDE:
                # GROUPS (Roles):
                #   - description: Human-readable explanation of the role.
                #   - color: Display color formatted as "R,G,B,A" (values 0-255).
                #   - prefix: Chat prefix displayed before player name (e.g. "[Admin] ").
                #   - suffix: Chat suffix displayed after player name (e.g. " ★").
                #   - permissions: List of custom string permission nodes.
                #                  Supports wildcards: "avrix.commands.*"
                #                  Supports negations (refusals): "-avrix.commands.stop"
                #   - capabilities: Standard Project Zomboid native capabilities.
                #                   Use "*" to grant all game capabilities.
                #   - parents: List of parent group names to inherit permissions from.
                #
                # USERS:
                #   - Keys can be player Usernames (e.g. "John Doe") OR 64-bit SteamIDs.
                #   - group: The primary role name assigned to the player.
                #   - permissions: Direct permanent permission nodes for this player.
                #   - temporaryPermissions: Map of permission node -> ISO-8601 expiration date.
                #                           Format: "YYYY-MM-DDTHH:MM:SSZ" (e.g. "2026-12-31T23:59:59Z")
                # =========================================================================

                groups:
                  admin:
                    description: "Server Administrator with full root access"
                    color: "255,50,50,255"
                    prefix: "Admin "
                    suffix: ""
                    permissions:
                      - "*"
                    capabilities:
                      - "*"
                    parents: []

                  moderator:
                    description: "Server Moderator - all capabilities except core server control"
                    color: "50,255,50,255"
                    prefix: "Mod "
                    suffix: ""
                    permissions: []
                    capabilities:
                      - "LoginOnServer"
                      - "PriorityLogin"
                      - "CantBeKickedIfTooLaggy"
                      - "ToggleGodModHimself"
                      - "ToggleGodModEveryone"
                      - "ToggleInvisibleHimself"
                      - "ToggleInvisibleEveryone"
                      - "ToggleNoclipHimself"
                      - "ToggleNoclipEveryone"
                      - "SeePlayersConnected"
                      - "TeleportToPlayer"
                      - "TeleportToCoordinates"
                      - "TeleportPlayerToAnotherPlayer"
                      - "SeePublicServerOptions"
                      - "CanOpenLockedDoors"
                      - "CanGoInsideSafehouses"
                      - "CanAlwaysJoinServer"
                      - "SeesInvisiblePlayers"
                      - "CanSeePlayersStats"
                      - "CanSeeMessageForAdmin"
                      - "PVPLogTool"
                      - "CantBeKickedByAnticheat"
                      - "CantBeBannedByAnticheat"
                      - "SeeWorldMap"
                      - "UIManagerProcessCommands"
                      - "MakeEventsAlarmGunshot"
                      - "StartStopRain"
                      - "AddItem"
                      - "AddXP"
                      - "SeeNetworkUsers"
                      - "CreateStory"
                      - "UseLootZed"
                      - "UseLootLog"
                      - "UseDebugContextMenu"
                      - "KickUser"
                      - "BanUnbanUser"
                      - "DisplayServerMessage"
                      - "AdminChat"
                      - "InspectPlayerInventory"
                    parents:
                      - "user"

                  priority:
                    description: "Player with server login queue priority"
                    color: "230,230,230,255"
                    prefix: "Priority "
                    suffix: ""
                    permissions: []
                    capabilities:
                      - "LoginOnServer"
                      - "PriorityLogin"
                      - "CantBeKickedIfTooLaggy"
                    parents:
                      - "user"

                  vip:
                    description: "VIP Supporter role example"
                    color: "255,215,0,255"
                    prefix: "VIP "
                    suffix: ""
                    permissions: []
                    capabilities:
                      - "PriorityLogin"
                    parents:
                      - "user"

                  user:
                    description: "Default Survivor"
                    color: "255,255,255,255"
                    prefix: ""
                    suffix: ""
                    permissions: []
                    capabilities:
                      - "LoginOnServer"
                    parents: []

                users: {}
                  # Add user-specific assignments here. Examples are intentionally commented out
                  # so a fresh installation never grants elevated access to a real player.
                  #
                  # "Example UserName":
                  #   group: "admin"
                  #   permissions:
                  #     - "example.custom.permission"
                  #
                  # 76561198012345678:
                  #   group: "vip"
                  #   temporaryPermissions:
                  #     "example.temporary.boost": "2026-12-31T23:59:59Z" # ISO 8601
                """;
        Path absolutePath = path.toAbsolutePath();
        Path parent = absolutePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = Files.createTempFile(parent, "avrix-permissions-", ".tmp");
        try {
            Files.writeString(temporary, defaultYaml);
            try {
                Files.move(temporary, absolutePath,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, absolutePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Programmatically creates and registers a new {@link ExtendedRole}.
     *
     * @param name                the unique role name
     * @param description         the human-readable role description
     * @param color               the display color
     * @param defaultCapabilities collection of native capabilities to grant
     * @param customPermissions   collection of custom permission strings
     * @return the newly registered {@link ExtendedRole}
     * @throws NullPointerException     if {@code name} is null
     * @throws IllegalArgumentException if {@code name} is blank or already exists
     */
    public static synchronized ExtendedRole createRole(String name,
                                          String description,
                                          Color color,
                                          Collection<Capability> defaultCapabilities,
                                          Collection<String> customPermissions) {
        Objects.requireNonNull(name, "Role name cannot be null");
        String cleanName = name.strip();
        if (cleanName.isEmpty()) {
            throw new IllegalArgumentException("Role name cannot be blank");
        }

        if (findRole(cleanName) != null) {
            throw new IllegalArgumentException("Role '%s' already exists".formatted(cleanName));
        }

        ExtendedRole role = new ExtendedRole(
                cleanName,
                description != null ? description : "",
                color != null ? color : Color.white
        );

        boolean bannedRole = "banned".equalsIgnoreCase(cleanName);
        if (!bannedRole) {
            role.addCapability(Capability.LoginOnServer);
        }
        if (defaultCapabilities != null) {
            for (Capability capability : defaultCapabilities) {
                if (capability != null && capability != Capability.None
                        && !(bannedRole && capability == Capability.LoginOnServer)) {
                    role.addCapability(capability);
                }
            }
        }

        if (customPermissions != null) {
            for (String permission : customPermissions) {
                if (permission != null && !permission.isBlank()) {
                    role.addPermission(permission);
                }
            }
        }

        if (isImmutableRole(cleanName)) {
            role.setReadOnly();
        }

        RoleDefinitionEvents.observe(Source.API, Reason.ROLE_CREATED, definitionPersistence(), null, () -> {
            List<Role> allRoles = Roles.getRoles();
            int position = allRoles.isEmpty() ? 0 : allRoles.getFirst().getPosition() - 1;
            role.setPosition(position);
            allRoles.add(role);
            allRoles.sort(Comparator.comparingInt(Role::getPosition));
            return saveRoleDefinition(role);
        });
        return role;
    }

    /**
     * Programmatically creates and registers a new {@link ExtendedRole} with varargs permissions.
     *
     * @param name                the unique role name
     * @param description         the role description
     * @param color               the display color
     * @param defaultCapabilities collection of native capabilities
     * @param customPermissions   varargs of permission strings
     * @return the newly registered {@link ExtendedRole}
     */
    public static ExtendedRole createRole(String name,
                                          String description,
                                          Color color,
                                          Collection<Capability> defaultCapabilities,
                                          String... customPermissions) {
        return createRole(
                name,
                description,
                color,
                defaultCapabilities,
                customPermissions != null ? Arrays.asList(customPermissions) : Collections.emptyList()
        );
    }

    /**
     * Returns the dedicated permissions database connection.
     *
     * @return active connection or {@code null}
     */
    private static Connection getDatabaseConnection() {
        Connection connection = DatabasePermissionsHelper.getConnection();
        return connection != null ? connection : worldConnection;
    }

    /**
     * Persists a role definition to the SQLite database and synchronizes it across connected clients if
     * network is ready.
     *
     * @param role the role instance to persist
     */
    public static synchronized void saveRoleToDatabase(Role role) {
        if (role != null) {
            RoleDefinitionEvents.observe(Source.API, Reason.ROLE_SAVED, definitionPersistence(),
                    role.getName(), () -> saveRoleDefinition(role));
        }
    }

    private static Persistence definitionPersistence() {
        return GameServer.server
                ? worldConnection == null ? Persistence.UNKNOWN : PermissionEvents.persistence(worldConnection)
                : Persistence.RUNTIME_ONLY;
    }

    private static boolean saveRoleDefinition(Role role) {
        if (GameServer.server && ServerWorldDatabase.instance != null) {
            try {
                ServerWorldDatabase.instance.saveRole(role);
                if (GameServer.udpEngine != null && GameServer.udpEngine.connections != null) {
                    INetworkPacket.sendToAll(PacketTypes.PacketType.Roles, new Object[0]);
                }
            } catch (Exception ex) {
                LOGGER.error("Failed to persist role '{}' into database", role.getName(), ex);
                return false;
            }
        }
        return true;
    }

    /**
     * Persists changed YAML roles and broadcasts one role registry update.
     */
    private static void persistConfiguredRoles(List<ExtendedRole> changed) {
        if (!GameServer.server || ServerWorldDatabase.instance == null || changed.isEmpty()) {
            return;
        }
        try {
            for (ExtendedRole role : changed) {
                PENDING_ROLE_SAVES.add(normalizeIdentifier(role.getName()));
            }
            for (ExtendedRole role : changed) {
                String key = normalizeIdentifier(role.getName());
                if (worldConnection != null) {
                    DatabasePermissionsHelper.saveConfiguredRole(worldConnection, role,
                            YAML_CREATED_ROLES.contains(key),
                            () -> ServerWorldDatabase.instance.saveRole(role));
                } else {
                    ServerWorldDatabase.instance.saveRole(role);
                }
                PENDING_ROLE_SAVES.remove(key);
            }
            if (GameServer.udpEngine != null && GameServer.udpEngine.connections != null) {
                INetworkPacket.sendToAll(PacketTypes.PacketType.Roles, new Object[0]);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to persist changes to the role registry", ex);
        }
    }

    /**
     * Deletes a custom role from memory, database, and connected clients.
     *
     * @param roleName  the unique name of the role to delete
     * @param adminName the username of the administrator issuing the deletion
     * @return {@code true} if deleted successfully; {@code false} if not found or read-only
     */
    public static synchronized boolean deleteRole(String roleName, String adminName) {
        if (roleName == null || roleName.isBlank()) {
            return false;
        }
        if (isImmutableRole(roleName)) {
            LOGGER.warn("Attempted to delete immutable system role: '{}'", roleName);
            return false;
        }

        Role role = findRole(roleName);
        if (role == null || role.isReadOnly()) {
            return false;
        }

        Persistence persistence = role.getId() <= 0 ? Persistence.RUNTIME_ONLY : definitionPersistence();
        return RoleDefinitionEvents.observe(Source.API, Reason.ROLE_REMOVED, persistence, null,
                () -> removeRoleDefinition(role, adminName));
    }

    private static boolean removeRoleDefinition(Role role, String adminName) {
        if (role.getId() <= 0) {
            Roles.getRoles().remove(role);
        } else if (GameServer.server && GameServer.udpEngine == null) {
            Role fallback = Roles.getDefaultForUser();
            if (fallback == null || fallback == role) {
                fallback = findRole("user");
            }
            if (fallback == null || ServerWorldDatabase.instance == null) {
                return false;
            }
            // Startup reconciliation runs before the vanilla deletion path can broadcast.
            ServerWorldDatabase.instance.removeRole(role, fallback);
            resetRemovedDefaults(role, fallback);
            Roles.getRoles().remove(role);
        } else if (GameServer.server) {
            Role fallback = findRole("user");
            if (fallback != null) {
                resetRemovedDefaults(role, fallback);
            }
            Roles.deleteRole(role.getName(), adminName != null ? adminName : "Server");
        } else {
            List<Role> allRoles = Roles.getRoles();
            if (allRoles != null) {
                allRoles.remove(role);
            }
        }
        String key = normalizeIdentifier(role.getName());
        YAML_CREATED_ROLES.remove(key);
        PENDING_ROLE_SAVES.remove(key);
        return true;
    }

    /**
     * Assigns a role to an online player entity, updating active network connections and SQLite database.
     *
     * @param player   the online player entity
     * @param roleName the name of the role to assign
     * @return {@code true} if assigned successfully; {@code false} if not found
     */
    public static synchronized boolean assignRole(IsoPlayer player, String roleName) {
        Role role = findRole(roleName);
        return player != null && role != null
                && assignAccountRole(player, connectionFor(player), player.getUsername(), role, null);
    }

    /**
     * Assigns a role to a specific active network connection and its associated player entities.
     *
     * @param connection the target client network connection
     * @param roleName   the name of the role to assign
     * @return {@code true} if assigned successfully; {@code false} if not found
     */
    public static synchronized boolean assignRole(UdpConnection connection, String roleName) {
        if (connection == null || roleName == null || roleName.isBlank()) {
            return false;
        }
        Role role = findRole(roleName);
        if (role == null) {
            return false;
        }

        boolean foundPlayer = false;
        boolean assigned = true;
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player == null) {
                    continue;
                }
                foundPlayer = true;
                assigned &= assignAccountRole(player, connection, player.getUsername(), role, null);
            }
        }
        return foundPlayer ? assigned : assignAccountRole(null, connection, connection.getUserName(), role, null);
    }

    /**
     * Assigns a role to a player identified by Username (including spaces) or 64-bit SteamID.
     *
     * @param identifier in-game username or SteamID64
     * @param roleName   the target role name
     * @return {@code true} if assigned; {@code false} if not found or persistence failed
     */
    public static synchronized boolean assignRole(String identifier, String roleName) {
        if (identifier == null || identifier.isBlank() || roleName == null || roleName.isBlank()) {
            return false;
        }

        Role role = findRole(roleName);
        return GameServer.server && role != null
                && assignAccountRole(findOnlinePlayer(identifier), null, identifier, role, null);
    }

    private static IsoPlayer findOnlinePlayer(String identifier) {
        String key = normalizeIdentifier(identifier);
        if (GameServer.server && GameServer.Players != null && !key.isEmpty()) {
            for (IsoPlayer player : GameServer.Players) {
                if (player != null && (key.equals(normalizeIdentifier(player.getUsername()))
                        || key.equals(getSteamID(player)))) {
                    return player;
                }
            }
        }
        return null;
    }

    private static UdpConnection connectionFor(IsoPlayer player) {
        return GameServer.server && GameServer.udpEngine != null && player != null
                ? GameServer.getConnectionFromPlayer(player) : null;
    }

    private static boolean assignAccountRole(IsoPlayer player, UdpConnection connection, String identifier,
                                             Role role, TemporaryRoleEntry temporary) {
        String username = player != null && player.getUsername() != null ? player.getUsername() : identifier;
        long connectionSteamId = connection != null ? connection.getSteamId() : 0;
        String steamId = connectionSteamId != 0 ? Long.toUnsignedString(connectionSteamId) : getSteamID(player);
        TemporaryRoleEntry previousTemporary = temporaryRole(username, steamId);
        Connection database = GameServer.server ? getDatabaseConnection() : null;
        Persistence persistence = Persistence.RUNTIME_ONLY;
        if (database != null && !normalizeIdentifier(username).isEmpty()) {
            try {
                String lookup = normalizeIdentifier(username);
                RoleAccount account = DatabasePermissionsHelper.findRoleAccount(database, lookup);
                if (account == null || !DatabasePermissionsHelper.saveRoleAssignment(
                        database, account, steamId, role, temporary)) {
                    return false;
                }
                if (previousTemporary == null) {
                    previousTemporary = temporaryRole(account.username(), account.steamId());
                }
                clearTemporaryRole(account.username(), account.steamId());
                username = account.username();
                persistence = PermissionEvents.persistence(database);
            } catch (SQLException ex) {
                LOGGER.error("Failed to assign role '{}' to '{}'", role.getName(), username, ex);
                return false;
            }
        } else if (player == null && (connection == null || !normalizeIdentifier(username).isEmpty())) {
            return false;
        }

        clearTemporaryRole(username, steamId);
        if (temporary != null) {
            TEMPORARY_USER_ROLES.put(normalizeIdentifier(username), temporary);
        }
        if (player != null || connection != null) {
            Reason reason;
            if (temporary != null) {
                reason = previousTemporary == null ? Reason.TEMPORARY_GRANTED : Reason.TEMPORARY_REPLACED;
            } else {
                reason = previousTemporary == null ? Reason.ASSIGNED : Reason.TEMPORARY_CLEARED;
            }
            updateLiveRole(player, connection != null ? connection : connectionFor(player), role, true,
                    new Assignment(Source.API, reason, username, temporary != null ? temporary : previousTemporary,
                            persistence));
        }
        return true;
    }

    private static String configuredGroup(Map<String, String> groups, String username, String steamId) {
        String group = groups.get(normalizeIdentifier(username));
        return group != null || steamId == null ? group : groups.get(steamId);
    }

    private static TemporaryRoleEntry temporaryRole(String username, String steamId) {
        TemporaryRoleEntry temporary = TEMPORARY_USER_ROLES.get(normalizeIdentifier(username));
        return temporary != null || steamId == null ? temporary : TEMPORARY_USER_ROLES.get(steamId);
    }

    private static void updateLiveRole(IsoPlayer player, UdpConnection connection, Role role, boolean useVanilla,
                                       Assignment assignment) {
        Role oldRole = player != null ? player.getRole() : connection.getRole();
        Role oldChatRole = connection != null ? connection.getRole() : oldRole;
        updateLiveRole(player, connection, role, useVanilla, hasCapability(oldChatRole, Capability.AdminChat),
                assignment);
    }

    private static void updateLiveRole(IsoPlayer player, UdpConnection connection, Role role, boolean useVanilla,
                                       boolean hadChat, Assignment assignment) {
        Role oldRole = player != null ? player.getRole() : connection.getRole();
        if (!(useVanilla && player != null && oldRole != role && canUseVanillaRoleChange(player.getUsername())
                && applyVanillaRoleChange(player.getUsername(), role))) {
            boolean connectionChanged = connection != null && connection.getRole() != role;
            if (connectionChanged) {
                connection.setRole(role);
            }
            if (player != null && (oldRole != role || connectionChanged)) {
                boolean roleChanged = oldRole != role;
                if (roleChanged) {
                    player.setRole(role);
                    if (oldRole != null && role != null) {
                        // 42.23.0 setRole revokes old cheats; restore newly allowed cheats like native changeRole.
                        player.grantCheats(oldRole.getCapabilities(), role.getCapabilities());
                    }
                }
                synchronizeAdminChat(player, hadChat, role);
                // Initial login is serialized by sendPlayerConnected after this hook.
                if (assignment.reason() != Reason.LOGIN && GameServer.server && GameServer.udpEngine != null) {
                    INetworkPacket.sendToAll(PacketTypes.PacketType.PlayerRole, player);
                    INetworkPacket.sendToAll(PacketTypes.PacketType.Cheats, player);
                }
            }
        }
        PermissionEvents.publishRoleAssignment(player, oldRole, role, assignment.source(), assignment.reason(),
                assignment.identifier(), null, assignment.temporary(), assignment.persistence());
    }

    private record Assignment(Source source, Reason reason, String identifier, TemporaryRoleEntry temporary,
                              Persistence persistence) {
    }

    private static void synchronizeAdminChat(IsoPlayer player, boolean wasMember, Role role) {
        if (GameServer.server && ChatServer.isInited()) {
            boolean isMember = hasCapability(role, Capability.AdminChat);
            if (isMember && !wasMember) {
                ChatServer.getInstance().joinAdminChat(player.getOnlineID());
            } else if (!isMember && wasMember) {
                ChatServer.getInstance().leaveAdminChat(player.getOnlineID());
            }
        }
    }

    /**
     * Returns whether the vanilla role-change pipeline can be used for the given user.
     *
     * @param username target username
     * @return {@code true} when the server database is available
     */
    private static boolean canUseVanillaRoleChange(String username) {
        return GameServer.server
                && GameServer.udpEngine != null
                && ServerWorldDatabase.instance != null
                && username != null
                && !username.isBlank();
    }

    /**
     * Applies a role change through the vanilla pipeline to preserve client and gameplay side effects.
     *
     * @param username target username
     * @param role     target role
     * @return {@code true} if the change was applied
     */
    private static boolean applyVanillaRoleChange(String username, Role role) {
        try {
            String result = PermissionEvents.applyProgrammaticRoleUpdate(
                    () -> GameServer.changeRole("Avrix", null, username, role.getName()));
            IsoPlayer changed = GameServer.getPlayerByUserName(username);
            boolean applied = changed != null
                    && changed.getRole() != null
                    && changed.getRole().getName().equalsIgnoreCase(role.getName());
            if (!applied) {
                LOGGER.warn("Vanilla role change for '{}' failed: {}", username, result);
            }
            return applied;
        } catch (SQLException ex) {
            LOGGER.error("Failed to change role for '{}' through the vanilla pipeline", username, ex);
            return false;
        }
    }

    /**
     * Removes temporary role tracking for the given username and SteamID.
     *
     * @param username username or {@code null}
     * @param steamId  SteamID64 or {@code null}
     */
    private static void clearTemporaryRole(String username, String steamId) {
        if (username != null && !username.isBlank()) {
            TEMPORARY_USER_ROLES.remove(normalizeIdentifier(username));
        }
        if (steamId != null && !steamId.isBlank()) {
            TEMPORARY_USER_ROLES.remove(normalizeIdentifier(steamId));
        }
    }

    /**
     * Finds a role in the registry by name using case-insensitive matching.
     *
     * @param roleName role identifier name
     * @return matching role or null if not found
     */
    private static Role findRole(String roleName) {
        if (roleName == null || roleName.isBlank()) {
            return null;
        }
        String clean = normalizeIdentifier(roleName);

        List<Role> allRoles = Roles.getRoles();
        if (allRoles != null) {
            for (Role r : allRoles) {
                if (r != null && r.getName() != null && normalizeIdentifier(r.getName()).equalsIgnoreCase(clean)) {
                    return r;
                }
            }
        }
        return Roles.getRole(roleName);
    }

    /**
     * Grants a permanent custom permission node directly to a player's username or SteamID64.
     *
     * @param identifier     the player username or SteamID64
     * @param permissionNode the permission string (can start with '-' for explicit negation)
     * @return {@code true} if granted, {@code false} if parameters are invalid
     */
    public static boolean grantPermissionToPlayer(String identifier, String permissionNode) {
        return grantPermissionToPlayer(identifier, permissionNode, (Instant) null);
    }

    /**
     * Grants a temporary custom permission node expiring after a specific relative duration.
     *
     * @param identifier     the player username or SteamID64
     * @param permissionNode the permission string
     * @param duration       duration amount
     * @param unit           time unit
     * @return {@code true} if granted, {@code false} if parameters are invalid
     */
    public static boolean grantPermissionToPlayer(
            String identifier, String permissionNode, long duration, TimeUnit unit) {
        if (duration <= 0 || unit == null) {
            return false;
        }
        return grantPermissionToPlayer(identifier, permissionNode, Instant.now().plusMillis(unit.toMillis(duration)));
    }

    /**
     * Grants a temporary custom permission node expiring at a specific absolute timestamp.
     *
     * @param identifier     the player username or SteamID64
     * @param permissionNode the permission string
     * @param expirationDate absolute expiration instant (or {@code null} for permanent)
     * @return {@code true} if granted, {@code false} if parameters are invalid
     */
    public static synchronized boolean grantPermissionToPlayer(
            String identifier, String permissionNode, Instant expirationDate) {
        if (identifier == null || identifier.isBlank() || permissionNode == null || permissionNode.isBlank()
                || (expirationDate != null && !expirationDate.isAfter(Instant.now()))) {
            return false;
        }

        String userKey = normalizeIdentifier(identifier);
        String nodeKey = permissionNode.strip().toLowerCase(Locale.ROOT);
        PlayerPermission record = new PlayerPermission(nodeKey, expirationDate);

        Connection conn = getDatabaseConnection();
        if (conn != null && !DatabasePermissionsHelper.savePlayerPermission(
                conn, userKey, nodeKey, expirationDate)) {
            LOGGER.error("Failed to persist permission '{}' for user '{}' into SQLite", nodeKey, userKey);
            return false;
        }

        PlayerPermission previous = CUSTOM_PLAYER_PERMISSIONS
                .computeIfAbsent(userKey, _ -> new ConcurrentHashMap<>())
                .put(nodeKey, record);

        LOGGER.info("Granted permission '{}' to '{}' (expires: {})", nodeKey, userKey, expirationDate);
        if (!record.equals(previous) && !isActive(yamlPermissionsFor(userKey), nodeKey)) {
            Reason reason;
            if (record.isTemporary()) {
                reason = previous == null ? Reason.TEMPORARY_GRANTED : Reason.TEMPORARY_REPLACED;
            } else {
                reason = previous == null ? Reason.GRANTED : Reason.REPLACED;
            }
            PermissionEvents.publishGrant(identifier, permissionNode, previous, record, Source.API, reason,
                    PermissionEvents.persistence(conn));
        }
        return true;
    }

    /**
     * Revokes a programmatically granted node from a player's username or SteamID64.
     * Declarative grants remain active until removed from the configuration or expired.
     *
     * @param identifier     the player username or SteamID64
     * @param permissionNode the permission string to revoke
     * @return {@code true} if revoked; {@code false} if absent or invalid
     */
    public static synchronized boolean revokePermissionFromPlayer(String identifier, String permissionNode) {
        if (identifier == null || identifier.isBlank() || permissionNode == null || permissionNode.isBlank()) {
            return false;
        }

        String userKey = normalizeIdentifier(identifier);
        String nodeKey = permissionNode.strip().toLowerCase(Locale.ROOT);

        Map<String, PlayerPermission> userNodes = CUSTOM_PLAYER_PERMISSIONS.get(userKey);
        if (userNodes == null || !userNodes.containsKey(nodeKey)) {
            return false;
        }

        Connection conn = getDatabaseConnection();
        if (conn != null && !DatabasePermissionsHelper.deletePlayerPermission(conn, userKey, nodeKey)) {
            LOGGER.error("Failed to delete permission '{}' for user '{}' from SQLite", nodeKey, userKey);
            return false;
        }

        PlayerPermission previous = userNodes.remove(nodeKey);
        if (userNodes.isEmpty()) {
            CUSTOM_PLAYER_PERMISSIONS.remove(userKey, userNodes);
        }
        LOGGER.info("Revoked permission '{}' from '{}'", nodeKey, userKey);
        if (!isActive(yamlPermissionsFor(userKey), nodeKey)) {
            PermissionEvents.publishRevocation(identifier, permissionNode, previous, Source.API, Reason.REVOKED,
                    PermissionEvents.persistence(conn));
        }
        return true;
    }

    /**
     * Loads all persistent player permissions from SQLite into RAM cache.
     *
     * @param fallbackConnection connection used when the dedicated one is unavailable
     */
    public static synchronized void loadDatabasePlayerPermissions(Connection fallbackConnection) {
        if (GameServer.server) {
            worldConnection = fallbackConnection;
            DatabasePermissionsHelper.setWorldOpen(fallbackConnection != null);
        }
        CUSTOM_PLAYER_PERMISSIONS.clear();
        Connection connection = getDatabaseConnection();
        DatabasePermissionsHelper.loadAllPlayerPermissions(
                connection != null ? connection : fallbackConnection,
                CUSTOM_PLAYER_PERMISSIONS
        );
    }

    /**
     * Loads all persistent temporary role assignments from SQLite into RAM cache.
     *
     * @param fallbackConnection connection used when the dedicated one is unavailable
     */
    public static synchronized void loadDatabaseTemporaryRoles(Connection fallbackConnection) {
        TEMPORARY_USER_ROLES.clear();
        Connection connection = getDatabaseConnection();
        DatabasePermissionsHelper.loadAllTemporaryRoles(
                connection != null ? connection : fallbackConnection,
                TEMPORARY_USER_ROLES
        );
        if (GameServer.server && worldConnection != null && expiryOwner == null) {
            Object owner = new Object();
            Scheduler.get().runRepeatingOnTick(owner, Duration.ZERO, EXPIRY_INTERVAL,
                    () -> runScheduledExpiry(owner));
            expiryOwner = owner;
        }
    }

    /**
     * Sends an in-game chat message to an online player when their permission expires.
     */
    private static void notifyPlayerExpired(String identifier, String node) {
        if (!GameServer.server || GameServer.Players == null) {
            return;
        }

        for (int i = 0; i < GameServer.Players.size(); i++) {
            IsoPlayer player = GameServer.Players.get(i);
            if (player != null && player.getUsername() != null) {
                String pName = normalizeIdentifier(player.getUsername());
                String pSteam = getSteamID(player);

                if (identifier.equalsIgnoreCase(pName) || identifier.equals(pSteam)) {
                    UdpConnection connection = connectionFor(player);
                    if (connection != null && ChatServer.isInited()) {
                        ChatServer.getInstance().sendMessageToServerChat(
                                connection,
                                String.format("Your temporary permission '%s' has expired.", node)
                        );
                    }
                    break;
                }
            }
        }
    }

    /**
     * Clears all programmatically granted personal permissions assigned to a player.
     *
     * @param identifier the target username or SteamID64
     */
    public static synchronized void clearPlayerPermissions(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return;
        }

        String userKey = normalizeIdentifier(identifier);
        Map<String, PlayerPermission> nodes = CUSTOM_PLAYER_PERMISSIONS.get(userKey);
        if (nodes == null || nodes.isEmpty()) {
            return;
        }

        Connection conn = getDatabaseConnection();
        if (conn != null && !DatabasePermissionsHelper.deleteAllPlayerPermissions(conn, userKey)) {
            LOGGER.error("Failed to clear persistent permissions for user '{}'", userKey);
            return;
        }

        Set<String> removedNodes = new HashSet<>(nodes.keySet());
        CUSTOM_PLAYER_PERMISSIONS.remove(userKey);
        LOGGER.info("Cleared {} permission(s) for '{}'", removedNodes.size(), userKey);
        for (String node : removedNodes) {
            if (!isActive(yamlPermissionsFor(userKey), node)) {
                PermissionEvents.publishRevocation(userKey, node, nodes.get(node), Source.API, Reason.CLEARED,
                        PermissionEvents.persistence(conn));
            }
        }
    }

    /**
     * Retrieves an unmodifiable snapshot view of active permission string nodes assigned to a player.
     * Expired grants are excluded even before the next cleanup tick.
     *
     * @param identifier the target username or SteamID64
     * @return an unmodifiable set of active permission nodes
     */
    public static Set<String> getPlayerPermissions(String identifier) {
        return getPlayerPermissionEntries(identifier).stream()
                .filter(permission -> !permission.isNegated())
                .map(PlayerPermission::node)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Retrieves an unmodifiable collection of active {@link PlayerPermission} domain records for a player.
     *
     * @param identifier the target username or SteamID64
     * @return collection of player permissions with expiration metadata
     */
    public static Collection<PlayerPermission> getPlayerPermissionEntries(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return Collections.emptyList();
        }

        String userKey = normalizeIdentifier(identifier);
        Map<String, PlayerPermission> active = new LinkedHashMap<>();
        collectActivePermissions(active, CUSTOM_PLAYER_PERMISSIONS.getOrDefault(userKey, Map.of()));
        collectActivePermissions(active, yamlPermissionsFor(userKey));
        return List.copyOf(active.values());
    }

    private static void collectActivePermissions(Map<String, PlayerPermission> active,
                                                 Map<String, PlayerPermission> grants) {
        grants.forEach((node, grant) -> {
            if (!grant.isExpired()) {
                active.merge(node, grant, (first, second) -> first.expiration() == null
                        || second.expiration() != null && first.expiration().isAfter(second.expiration())
                        ? first : second);
            }
        });
    }

    /**
     * Evaluates whether a player possesses a specific permission node or native capability.
     * Supports negative nodes (e.g. {@code "-avrix.admin.stop"}), wildcards, and checks both Username and SteamID64.
     *
     * @param player         the target player
     * @param permissionNode the permission node or capability name
     * @return {@code true} if authorized; {@code false} otherwise
     */
    public static boolean hasPermission(IsoPlayer player, String permissionNode) {
        if (player == null || permissionNode == null || permissionNode.isBlank()) {
            return false;
        }

        if (Role.isUsingDebugMode()) {
            return true;
        }

        String target = permissionNode.strip().toLowerCase(Locale.ROOT);
        String username = player.getUsername() != null ? normalizeIdentifier(player.getUsername()) : "";
        String steamId = getSteamID(player);

        Role role = player.getRole();
        if (role == null) {
            role = Roles.getDefaultForUser();
        }

        // Explicit denials always win, regardless of the identity source.
        if (role instanceof ExtendedRole extendedRole && extendedRole.deniesPermission(target)) {
            return false;
        }
        if (!username.isEmpty() && checkDirectPermissions(username, target, true)) {
            return false;
        }
        if (steamId != null && checkDirectPermissions(steamId, target, true)) {
            return false;
        }

        // Positive direct grants.
        if (!username.isEmpty() && checkDirectPermissions(username, target, false)) {
            return true;
        }
        if (steamId != null && checkDirectPermissions(steamId, target, false)) {
            return true;
        }

        return hasPermission(role, permissionNode);
    }

    /**
     * Internal helper evaluating direct personal permissions mapped to an identifier.
     *
     * @param key           identifier key
     * @param target        target permission node
     * @param negationCheck whether checking for negative permissions
     * @return {@code true} if matched
     */
    private static boolean checkDirectPermissions(String key, String target, boolean negationCheck) {
        String prefix = negationCheck ? "-" : "";
        Map<String, PlayerPermission> manual = CUSTOM_PLAYER_PERMISSIONS.get(key);
        Map<String, PlayerPermission> yaml = yamlPermissionsFor(key);
        return matchesDirectPermission(manual, prefix, target) || matchesDirectPermission(yaml, prefix, target);
    }

    private static boolean matchesDirectPermission(Map<String, PlayerPermission> nodes, String prefix, String target) {
        if (nodes == null || nodes.isEmpty()) {
            return false;
        }
        if (prefix.isEmpty() && target.startsWith("-")) {
            return isActive(nodes, "*");
        }
        if (isActive(nodes, prefix + "*") || isActive(nodes, prefix + target)
                || isActive(nodes, prefix + target + ".*")) {
            return true;
        }
        for (int dot = target.lastIndexOf('.'); dot >= 0; dot = target.lastIndexOf('.', dot - 1)) {
            if (isActive(nodes, prefix + target.substring(0, dot + 1) + "*")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isActive(Map<String, PlayerPermission> nodes, String node) {
        PlayerPermission grant = nodes == null ? null : nodes.get(node);
        return grant != null && !grant.isExpired();
    }

    /**
     * Evaluates whether an active UDP connection possesses a specific permission node.
     *
     * @param connection     the network connection
     * @param permissionNode the permission node
     * @return {@code true} if authorized
     */
    public static boolean hasPermission(UdpConnection connection, String permissionNode) {
        if (connection == null || permissionNode == null || permissionNode.isBlank()) {
            return false;
        }

        if (Role.isUsingDebugMode()) {
            return true;
        }

        String target = permissionNode.strip().toLowerCase(Locale.ROOT);
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player != null && hasPermission(player, permissionNode)) {
                    return true;
                }
            }
        }

        String username = connection.getUserName() != null ? normalizeIdentifier(connection.getUserName()) : "";
        long steamId = connection.getSteamId();
        String steamIdStr = steamId != 0L ? Long.toUnsignedString(steamId) : null;

        if (!username.isEmpty() && checkDirectPermissions(username, target, true)) {
            return false;
        }
        if (steamIdStr != null && checkDirectPermissions(steamIdStr, target, true)) {
            return false;
        }
        if (!username.isEmpty() && checkDirectPermissions(username, target, false)) {
            return true;
        }
        if (steamIdStr != null && checkDirectPermissions(steamIdStr, target, false)) {
            return true;
        }

        Role role = connection.getRole();
        if (role == null) {
            role = Roles.getDefaultForUser();
        }

        return hasPermission(role, permissionNode);
    }

    /**
     * Evaluates whether a role possesses a specific permission node or capability.
     *
     * @param role           the role to evaluate
     * @param permissionNode the permission node or capability name
     * @return {@code true} if authorized
     */
    public static boolean hasPermission(Role role, String permissionNode) {
        if (role == null || permissionNode == null || permissionNode.isBlank()) {
            return false;
        }
        if (Role.isUsingDebugMode()) {
            return true;
        }

        String cleanNode = permissionNode.strip();
        if (role instanceof ExtendedRole er && er.hasPermission(cleanNode)) {
            return true;
        }

        Capability cap = findStandardCapability(cleanNode);
        return cap != null && role.hasCapability(cap);
    }

    /**
     * Evaluates whether an in-game player possesses a standard Project Zomboid {@link Capability}.
     *
     * @param player     the target player
     * @param capability the native capability to check
     * @return {@code true} if authorized
     */
    public static boolean hasCapability(IsoPlayer player, Capability capability) {
        if (player == null || capability == null || capability == Capability.None) {
            return false;
        }
        return Role.hasCapability(player, capability);
    }

    /**
     * Evaluates whether an active UDP network connection possesses a standard Project Zomboid {@link Capability}.
     *
     * @param connection the target network connection
     * @param capability the native capability to check
     * @return {@code true} if authorized
     */
    public static boolean hasCapability(UdpConnection connection, Capability capability) {
        if (connection == null || capability == null || capability == Capability.None) {
            return false;
        }
        if (Role.isUsingDebugMode()) {
            return true;
        }

        Role role = connection.getRole();
        if (role == null) {
            role = Roles.getDefaultForUser();
        }

        return role != null && role.hasCapability(capability);
    }

    /**
     * Evaluates whether a {@link Role} possesses a standard Project Zomboid {@link Capability}.
     *
     * @param role       the target role
     * @param capability the native capability to check
     * @return {@code true} if authorized
     */
    public static boolean hasCapability(Role role, Capability capability) {
        if (role == null || capability == null || capability == Capability.None) {
            return false;
        }
        return role.hasCapability(capability);
    }

    /**
     * Evaluates whether a player possesses a capability by their username.
     *
     * @param username   the target username
     * @param capability the native capability
     * @return {@code true} if authorized
     */
    public static boolean hasCapability(String username, Capability capability) {
        if (username == null || username.isBlank() || capability == null || capability == Capability.None) {
            return false;
        }

        if (Role.isUsingDebugMode()) {
            return true;
        }

        String clean = normalizeIdentifier(username);

        if (GameServer.server && GameServer.Players != null) {
            for (int i = 0; i < GameServer.Players.size(); i++) {
                IsoPlayer p = GameServer.Players.get(i);
                if (p != null && p.getUsername() != null && clean.equalsIgnoreCase(p.getUsername())) {
                    return hasCapability(p, capability);
                }
            }
        }

        if (ServerWorldDatabase.instance == null) {
            return false;
        }

        Connection conn = getDatabaseConnection();
        if (conn != null) {
            String resolved = DatabasePermissionsHelper.findUsernameByIdentifier(
                    conn, clean, Core.gameSaveWorld());
            if (resolved != null && !resolved.isBlank()) {
                clean = resolved;
            }
        }

        Role role = ServerWorldDatabase.instance.getUserRoleNameByUsername(clean);
        return role != null && role.hasCapability(capability);
    }

    /**
     * Resolves metadata key configured on the player's assigned {@link ExtendedRole}.
     *
     * @param player       target player
     * @param key          metadata key
     * @param defaultValue fallback value
     * @return metadata string value or defaultValue
     */
    public static String getRoleMeta(IsoPlayer player, String key, String defaultValue) {
        if (player != null && player.getRole() instanceof ExtendedRole extendedRole) {
            String val = extendedRole.getMeta(key);
            if (val != null) {
                return val;
            }
        }
        return defaultValue;
    }

    /**
     * Resolves the chat prefix for a player, preferring a YAML personal override over the role prefix.
     *
     * @param player       target player
     * @param defaultValue fallback value
     * @return resolved prefix
     */
    public static String getChatPrefix(IsoPlayer player, String defaultValue) {
        String personal = getPersonalStyle(player, CONFIGURED_USER_PREFIXES);
        if (personal != null) {
            return personal;
        }
        if (player != null && player.getRole() instanceof ExtendedRole extendedRole) {
            return extendedRole.getPrefix();
        }
        return defaultValue;
    }

    /**
     * Resolves the chat suffix for a player, preferring a YAML personal override over the role suffix.
     *
     * @param player       target player
     * @param defaultValue fallback value
     * @return resolved suffix
     */
    public static String getChatSuffix(IsoPlayer player, String defaultValue) {
        String personal = getPersonalStyle(player, CONFIGURED_USER_SUFFIXES);
        if (personal != null) {
            return personal;
        }
        if (player != null && player.getRole() instanceof ExtendedRole extendedRole) {
            return extendedRole.getSuffix();
        }
        return defaultValue;
    }

    /**
     * Looks up a personal style override by username or SteamID64.
     *
     * @param player  target player
     * @param styles  style map
     * @return override value or {@code null}
     */
    private static String getPersonalStyle(IsoPlayer player, Map<String, String> styles) {
        if (player == null || styles.isEmpty()) {
            return null;
        }
        if (player.getUsername() != null) {
            String value = styles.get(normalizeIdentifier(player.getUsername()));
            if (value != null) {
                return value;
            }
        }
        String steamId = getSteamID(player);
        return steamId != null ? styles.get(steamId) : null;
    }

    /**
     * Extracts and stringifies the 64-bit numeric SteamID from an in-game player entity.
     *
     * @param player the player entity
     * @return numeric SteamID string or {@code null} if not playing in Steam mode
     */
    private static String getSteamID(IsoPlayer player) {
        if (player == null) {
            return null;
        }
        long steamId = player.getSteamID();
        if (steamId != 0L) {
            return Long.toUnsignedString(steamId);
        }
        return null;
    }

    /**
     * Resolves a {@link Capability} enum value ignoring case.
     *
     * @param name the capability name
     * @return matching capability or null
     */
    private static Capability findStandardCapability(String name) {
        for (Capability capability : Capability.values()) {
            if (capability.name().equalsIgnoreCase(name)) {
                return capability;
            }
        }
        return null;
    }

    /**
     * Parses a string representation of RGBA color values into a {@link Color} object.
     *
     * @param rgba formatted RGBA string (e.g., {@code "255,50,50,255"})
     * @return parsed Project Zomboid {@link Color}
     */
    private static Color parseColor(String rgba) {
        if (rgba == null || rgba.isBlank()) {
            return Color.white;
        }
        try {
            String[] parts = rgba.split(",");
            if (parts.length < 3) {
                LOGGER.warn("Invalid color '{}'; expected R,G,B[,A]", rgba);
                return Color.white;
            }
            int r = Integer.parseInt(parts[0].trim());
            int g = Integer.parseInt(parts[1].trim());
            int b = Integer.parseInt(parts[2].trim());
            int a = parts.length > 3 ? Integer.parseInt(parts[3].trim()) : 255;
            if (isOutsideByteRange(r) || isOutsideByteRange(g)
                    || isOutsideByteRange(b) || isOutsideByteRange(a)) {
                LOGGER.warn("Color '{}' has values outside 0-255; values will be clamped", rgba);
            }
            return new Color(clampColor(r) / 255.0f, clampColor(g) / 255.0f,
                    clampColor(b) / 255.0f, clampColor(a) / 255.0f);
        } catch (Exception _) {
            LOGGER.warn("Invalid color '{}'; falling back to white", rgba);
            return Color.white;
        }
    }

    /**
     * Checks whether a color component is outside the byte range.
     *
     * @param value color component
     * @return {@code true} if the value needs clamping
     */
    private static boolean isOutsideByteRange(int value) {
        return value < 0 || value > 255;
    }

    /**
     * Clamps a color component to the 0-255 range.
     *
     * @param value color component
     * @return clamped value
     */
    private static int clampColor(int value) {
        return Math.max(0, Math.min(255, value));
    }

    /**
     * Cleans enclosing quotes, strips whitespace, and normalizes an identifier to lowercase.
     *
     * @param raw raw input identifier
     * @return normalized lowercase identifier
     */
    public static String normalizeIdentifier(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.strip();
        if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
            if (s.length() >= 2) {
                s = s.substring(1, s.length() - 1).strip();
            }
        }
        return s.toLowerCase(Locale.ROOT);
    }

    /**
     * Rebinds only the default slots that referenced the replaced role.
     *
     * @param previous role instance replaced in the registry
     * @param newRole  the updated ExtendedRole instance
     */
    private static void syncRolesStaticField(Role previous, ExtendedRole newRole) {
        for (String fieldName : List.of("defaultForAdmin", "defaultForUser", "defaultForNewUser",
                "defaultForModerator", "defaultForBanned", "defaultForPriorityUser", "defaultForObserver",
                "defaultForGM", "defaultForOverseer")) {
            updateRolesField(fieldName, previous, newRole);
        }
    }

    private static void resetRemovedDefaults(Role removed, Role fallback) {
        Map<String, String> defaults = Map.of(
                "defaultForAdmin", "admin", "defaultForUser", "user", "defaultForNewUser", "user",
                "defaultForModerator", "moderator", "defaultForBanned", "banned",
                "defaultForPriorityUser", "priority", "defaultForObserver", "observer",
                "defaultForGM", "gm", "defaultForOverseer", "gm");
        defaults.forEach((field, name) -> {
            Role replacement = findRole(name);
            if (replacement == null || replacement == removed) {
                replacement = fallback;
            }
            if (updateRolesField(field, removed, replacement)) {
                ServerWorldDatabase.instance.saveDefaultRole(replacement, field);
            }
        });
    }

    /**
     * Reflectively updates a static role field in {@link Roles}.
     *
     * @param fieldName the static field name
     * @param previous  the old role the field must reference
     * @param role      the role instance
     * @return whether the field referenced the old role
     */
    private static boolean updateRolesField(String fieldName, Role previous, Role role) {
        try {
            Field field = Roles.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            if (field.get(null) == previous) {
                field.set(null, role);
                return true;
            }
        } catch (ReflectiveOperationException ex) {
            LOGGER.warn("Failed to synchronize Roles.{}", fieldName, ex);
        }
        return false;
    }
}
