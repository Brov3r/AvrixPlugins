package io.github.brov3r.survivex.access;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.permissions.ExtendedRole;
import com.avrix.api.permissions.PermissionsManager;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Color;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Registers the {@code /role} command for managing roles, inheritance and assignments.
 * <p>
 * The command keeps its own whitelist of operations. Each operation requires the base command
 * permission {@code survivex.role} and its own {@code survivex.role.<operation>} node, so a grant
 * for listing roles never unlocks edits. Console and RCON senders bypass player permissions through
 * the shared command book and are not limited by the SurviveX system-role rules. Every reply is read
 * from the configured message catalog.
 */
public final class RoleCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(RoleCommands.class);

    private static final String COMMAND = "role";
    private static final String PERMISSION = "survivex.role";
    private static final String PERMISSION_PREFIX = PERMISSION + ".";
    private static final String DENIED = "denied";
    private static final String FAILED = "failed";

    private static final String MSG_LIST_HEADER = "role-list-header";
    private static final String MSG_LIST_ENTRY = "role-list-entry";
    private static final String MSG_LIST_EMPTY = "role-list-empty";
    private static final String MSG_NOT_FOUND = "role-not-found";
    private static final String MSG_EXISTS = "role-exists";
    private static final String MSG_CREATED = "role-created";
    private static final String MSG_DELETED = "role-deleted";
    private static final String MSG_IMMUTABLE = "role-immutable";
    private static final String MSG_READ_ONLY = "role-read-only";
    private static final String MSG_DEFAULT = "role-default";
    private static final String MSG_REFERENCED = "role-referenced";
    private static final String MSG_GIVE_SUCCESS = "role-give-success";
    private static final String MSG_GIVE_FAILED = "role-give-failed";
    private static final String MSG_TEMP_SUCCESS = "role-temp-success";
    private static final String MSG_TEMP_FAILED = "role-temp-failed";
    private static final String MSG_DURATION_INVALID = "role-duration-invalid";
    private static final String MSG_REMOVE_SUCCESS = "role-remove-success";
    private static final String MSG_REMOVE_FAILED = "role-remove-failed";
    private static final String MSG_GRANT_SUCCESS = "role-grant-success";
    private static final String MSG_GRANT_EXISTS = "role-grant-exists";
    private static final String MSG_REVOKE_SUCCESS = "role-revoke-success";
    private static final String MSG_REVOKE_MISSING = "role-revoke-missing";
    private static final String MSG_PARENT_ADDED = "role-parent-added";
    private static final String MSG_PARENT_EXISTS = "role-parent-exists";
    private static final String MSG_PARENT_REMOVED = "role-parent-removed";
    private static final String MSG_PARENT_MISSING = "role-parent-missing";
    private static final String MSG_PARENT_SELF = "role-parent-self";
    private static final String MSG_PARENT_CYCLE = "role-parent-cycle";
    private static final String MSG_PARENT_NOT_FOUND = "role-parent-not-found";
    private static final String MSG_SET_SUCCESS = "role-set-success";
    private static final String MSG_COLOR_INVALID = "role-color-invalid";
    private static final String MSG_META_SET = "role-meta-set";
    private static final String MSG_META_CLEARED = "role-meta-cleared";
    private static final String MSG_INFO_HEADER = "role-info-header";
    private static final String MSG_INFO_YES = "role-info-yes";
    private static final String MSG_INFO_NO = "role-info-no";
    private static final String MSG_INFO_DESCRIPTION = "role-info-description";
    private static final String MSG_INFO_COLOR = "role-info-color";
    private static final String MSG_INFO_CHAT = "role-info-chat";
    private static final String MSG_INFO_PARENTS = "role-info-parents";
    private static final String MSG_INFO_PERMISSIONS = "role-info-permissions";
    private static final String MSG_INFO_METADATA = "role-info-metadata";
    private static final String MSG_INFO_NONE = "role-info-none";
    private static final String MSG_INVALID_NAME = "role-invalid-name";
    private static final String MSG_EXTENDED_REQUIRED = "role-extended-required";

    private static final String USAGE = "role list | info <role> | create <role> | delete <role> | "
            + "give <player> <role> | temp <player> <role> <duration> | remove <player> | "
            + "grant|revoke <role> <permission> | parent <role> add|remove <parent> | "
            + "set <role> color|description|prefix|suffix <value> | meta <role> <key> [value]";

    private static final Set<String> OPERATIONS = Set.of(
            "list", "info", "create", "delete", "give", "temp", "remove",
            "grant", "revoke", "parent", "set", "meta");

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry(MSG_LIST_HEADER, "Roles ({0}):"),
            Map.entry(MSG_LIST_ENTRY, "- {0} (parents: {1})"),
            Map.entry(MSG_LIST_EMPTY, "No roles exist yet."),
            Map.entry(MSG_NOT_FOUND, "Role '{0}' was not found."),
            Map.entry(MSG_EXISTS, "Role '{0}' already exists."),
            Map.entry(MSG_CREATED, "Created role '{0}'."),
            Map.entry(MSG_DELETED, "Deleted role '{0}'."),
            Map.entry(MSG_IMMUTABLE, "Role '{0}' is a protected system role and cannot be changed."),
            Map.entry(MSG_READ_ONLY, "Role '{0}' is read-only and cannot be changed."),
            Map.entry(MSG_DEFAULT, "Role '{0}' is a server default and cannot be deleted."),
            Map.entry(MSG_REFERENCED, "Role '{0}' is still a parent of {1} and cannot be deleted."),
            Map.entry(MSG_GIVE_SUCCESS, "Assigned role '{1}' to {0}."),
            Map.entry(MSG_GIVE_FAILED, "Could not assign role '{1}' to {0}."),
            Map.entry(MSG_TEMP_SUCCESS, "Assigned role '{1}' to {0} for {2}."),
            Map.entry(MSG_TEMP_FAILED, "Could not assign role '{1}' to {0} temporarily."),
            Map.entry(MSG_DURATION_INVALID, "Invalid duration '{0}'. Use a value such as 30m, 12h or 7d."),
            Map.entry(MSG_REMOVE_SUCCESS, "Reset {0} to the default role '{1}'."),
            Map.entry(MSG_REMOVE_FAILED, "Could not reset {0} to the default role."),
            Map.entry(MSG_GRANT_SUCCESS, "Granted permission '{1}' to role '{0}'."),
            Map.entry(MSG_GRANT_EXISTS, "Role '{0}' already has permission '{1}'."),
            Map.entry(MSG_REVOKE_SUCCESS, "Revoked permission '{1}' from role '{0}'."),
            Map.entry(MSG_REVOKE_MISSING, "Role '{0}' does not have permission '{1}'."),
            Map.entry(MSG_PARENT_ADDED, "Added parent '{1}' to role '{0}'."),
            Map.entry(MSG_PARENT_EXISTS, "Role '{0}' already inherits from '{1}'."),
            Map.entry(MSG_PARENT_REMOVED, "Removed parent '{1}' from role '{0}'."),
            Map.entry(MSG_PARENT_MISSING, "Role '{0}' does not inherit from '{1}'."),
            Map.entry(MSG_PARENT_SELF, "A role cannot inherit from itself."),
            Map.entry(MSG_PARENT_CYCLE, "Adding '{1}' as a parent of '{0}' would create an inheritance cycle."),
            Map.entry(MSG_PARENT_NOT_FOUND, "Parent role '{0}' was not found."),
            Map.entry(MSG_SET_SUCCESS, "Changed {1} of role '{0}' to '{2}'."),
            Map.entry(MSG_COLOR_INVALID, "Invalid color '{0}'. Use R,G,B or R,G,B,A with values from 0 to 255."),
            Map.entry(MSG_META_SET, "Set metadata '{1}' of role '{0}' to '{2}'."),
            Map.entry(MSG_META_CLEARED, "Cleared metadata '{1}' of role '{0}'."),
            Map.entry(MSG_INFO_HEADER, "Role '{0}' | read-only: {1}"),
            Map.entry(MSG_INFO_YES, "yes"),
            Map.entry(MSG_INFO_NO, "no"),
            Map.entry(MSG_INFO_DESCRIPTION, "Description: {0}"),
            Map.entry(MSG_INFO_COLOR, "Color: {0}"),
            Map.entry(MSG_INFO_CHAT, "Prefix: '{0}' | Suffix: '{1}'"),
            Map.entry(MSG_INFO_PARENTS, "Parents: {0}"),
            Map.entry(MSG_INFO_PERMISSIONS, "Permissions: {0}"),
            Map.entry(MSG_INFO_METADATA, "Metadata: {0}"),
            Map.entry(MSG_INFO_NONE, "none"),
            Map.entry(MSG_INVALID_NAME, "Role names must be 1 to {0} characters and contain no control characters."),
            Map.entry(MSG_EXTENDED_REQUIRED, "Role '{0}' does not support inheritance settings.")
    );

    /**
     * Prevents instantiation of the command registration utility.
     *
     * @throws UnsupportedOperationException always
     */
    private RoleCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the {@code /role} command and its message defaults.
     *
     * @param book shared command book that owns registration, permissions and messages
     * @throws NullPointerException if {@code book} is {@code null}
     */
    public static void register(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        book.messages(MESSAGES);
        book.add(COMMAND, "roles", USAGE, PERMISSION, 0, context -> execute(book, context));
    }

    private static String execute(CommandBook book, CommandContext context) {
        String operation = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if (!OPERATIONS.contains(operation)) {
            return book.usage(COMMAND);
        }
        if (!book.allowed(context, PERMISSION_PREFIX + operation)) {
            return book.text(DENIED);
        }
        return switch (operation) {
            case "list" -> list(book, context);
            case "info" -> info(book, context);
            case "create" -> create(book, context);
            case "delete" -> delete(book, context);
            case "give" -> give(book, context);
            case "temp" -> temp(book, context);
            case "remove" -> remove(book, context);
            case "grant" -> grant(book, context);
            case "revoke" -> revoke(book, context);
            case "parent" -> parent(book, context);
            case "set" -> set(book, context);
            case "meta" -> meta(book, context);
            default -> book.usage(COMMAND);
        };
    }

    private static String list(CommandBook book, CommandContext context) {
        if (context.length() != 1) {
            return book.usage(COMMAND);
        }
        List<String> entries = new ArrayList<>();
        for (Role role : Roles.getRoles()) {
            if (role == null) {
                continue;
            }
            entries.add(book.text(MSG_LIST_ENTRY, role.getName(), joined(book, parents(role))));
        }
        if (entries.isEmpty()) {
            return book.text(MSG_LIST_EMPTY);
        }
        return book.text(MSG_LIST_HEADER, entries.size()) + "\n" + String.join("\n", entries);
    }

    private static String info(CommandBook book, CommandContext context) {
        if (context.length() != 2) {
            return book.usage(COMMAND);
        }
        String name = context.getString(1, "").strip();
        Role role = RoleGraph.find(Roles.getRoles(), name);
        if (role == null) {
            return book.text(MSG_NOT_FOUND, name);
        }

        boolean readOnly = role.isReadOnly();
        ExtendedRole extended = role instanceof ExtendedRole candidate ? candidate : null;
        List<String> lines = new ArrayList<>();
        lines.add(book.text(MSG_INFO_HEADER, role.getName(),
                book.fragment(readOnly ? MSG_INFO_YES : MSG_INFO_NO)));
        lines.add(book.text(MSG_INFO_DESCRIPTION,
                role.getDescription() == null ? "" : role.getDescription()));
        lines.add(book.text(MSG_INFO_COLOR, RoleGraph.formatColor(role.getColor())));
        lines.add(book.text(MSG_INFO_CHAT,
                extended == null ? "" : extended.getPrefix(),
                extended == null ? "" : extended.getSuffix()));
        lines.add(book.text(MSG_INFO_PARENTS,
                joined(book, extended == null ? List.of() : extended.getParents())));
        lines.add(book.text(MSG_INFO_PERMISSIONS,
                joined(book, extended == null ? List.of() : extended.getPermissions())));
        lines.add(book.text(MSG_INFO_METADATA, metadata(book, extended)));
        return String.join("\n", lines);
    }

    private static String create(CommandBook book, CommandContext context) {
        if (context.length() != 2) {
            return book.usage(COMMAND);
        }
        String name = context.getString(1, "").strip();
        if (!RoleGraph.isValidRoleName(name)) {
            return book.text(MSG_INVALID_NAME, RoleGraph.MAX_NAME_LENGTH);
        }
        if (PermissionsManager.isImmutableRole(name)) {
            return book.text(MSG_IMMUTABLE, name);
        }
        if (!context.source().isConsole() && RoleGraph.isSystemRole(name)) {
            return book.text(MSG_IMMUTABLE, name);
        }
        if (RoleGraph.find(Roles.getRoles(), name) != null) {
            return book.text(MSG_EXISTS, name);
        }
        try {
            PermissionsManager.createRole(name, "", Color.white, List.of(), List.of());
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Could not create role '{}'", name, ex);
            return book.text(MSG_EXISTS, name);
        }
        return book.text(MSG_CREATED, name);
    }

    private static String delete(CommandBook book, CommandContext context) {
        if (context.length() != 2) {
            return book.usage(COMMAND);
        }
        String name = context.getString(1, "").strip();
        Role role = RoleGraph.find(Roles.getRoles(), name);
        if (role == null) {
            return book.text(MSG_NOT_FOUND, name);
        }
        String blocked = editingBlocked(book, context, role, true);
        if (blocked != null) {
            return blocked;
        }
        List<String> referrers = RoleGraph.referrers(role.getName(), Roles.getRoles());
        if (!referrers.isEmpty()) {
            return book.text(MSG_REFERENCED, role.getName(), String.join(", ", referrers));
        }
        return PermissionsManager.deleteRole(role.getName(), context.senderName())
                ? book.text(MSG_DELETED, role.getName())
                : book.text(FAILED);
    }

    private static String give(CommandBook book, CommandContext context) {
        if (context.length() != 3) {
            return book.usage(COMMAND);
        }
        String player = context.getString(1, "").strip();
        String name = context.getString(2, "").strip();
        if (player.isEmpty()) {
            return book.usage(COMMAND);
        }
        Role role = RoleGraph.find(Roles.getRoles(), name);
        if (role == null) {
            return book.text(MSG_NOT_FOUND, name);
        }
        return PermissionsManager.assignRole(player, role.getName())
                ? book.text(MSG_GIVE_SUCCESS, player, role.getName())
                : book.text(MSG_GIVE_FAILED, player, role.getName());
    }

    private static String temp(CommandBook book, CommandContext context) {
        if (context.length() != 4) {
            return book.usage(COMMAND);
        }
        String player = context.getString(1, "").strip();
        String name = context.getString(2, "").strip();
        String rawDuration = context.getString(3, "").strip();
        if (player.isEmpty() || rawDuration.isEmpty()) {
            return book.usage(COMMAND);
        }
        Role role = RoleGraph.find(Roles.getRoles(), name);
        if (role == null) {
            return book.text(MSG_NOT_FOUND, name);
        }
        Optional<Duration> duration = AccessDuration.parse(rawDuration);
        if (duration.isEmpty()) {
            return book.text(MSG_DURATION_INVALID, rawDuration);
        }
        Instant expiration;
        try {
            expiration = Instant.now().plus(duration.get());
        } catch (ArithmeticException | DateTimeException ex) {
            return book.text(MSG_DURATION_INVALID, rawDuration);
        }
        if (RoleGraph.find(Roles.getRoles(), RoleGraph.USER_ROLE) == null) {
            return book.text(MSG_NOT_FOUND, RoleGraph.USER_ROLE);
        }
        return PermissionsManager.assignTemporaryRole(
                        player, role.getName(), expiration, RoleGraph.USER_ROLE)
                ? book.text(MSG_TEMP_SUCCESS, player, role.getName(), RoleGraph.describeDuration(duration.get()))
                : book.text(MSG_TEMP_FAILED, player, role.getName());
    }

    private static String remove(CommandBook book, CommandContext context) {
        if (context.length() != 2) {
            return book.usage(COMMAND);
        }
        String player = context.getString(1, "").strip();
        if (player.isEmpty()) {
            return book.usage(COMMAND);
        }
        if (RoleGraph.find(Roles.getRoles(), RoleGraph.USER_ROLE) == null) {
            return book.text(MSG_NOT_FOUND, RoleGraph.USER_ROLE);
        }
        return PermissionsManager.assignRole(player, RoleGraph.USER_ROLE)
                ? book.text(MSG_REMOVE_SUCCESS, player, RoleGraph.USER_ROLE)
                : book.text(MSG_REMOVE_FAILED, player);
    }

    private static String grant(CommandBook book, CommandContext context) {
        if (context.length() != 3) {
            return book.usage(COMMAND);
        }
        String name = context.getString(1, "").strip();
        String permission = context.getString(2, "");
        if (!RoleGraph.isValidPermissionNode(permission)) {
            return book.usage(COMMAND);
        }
        Role role = RoleGraph.find(Roles.getRoles(), name);
        if (role == null) {
            return book.text(MSG_NOT_FOUND, name);
        }
        String blocked = editingBlocked(book, context, role);
        if (blocked != null) {
            return blocked;
        }
        if (!(role instanceof ExtendedRole extended)) {
            return book.text(MSG_EXTENDED_REQUIRED, role.getName());
        }
        if (!extended.addPermission(permission)) {
            return book.text(MSG_GRANT_EXISTS, role.getName(), permission);
        }
        PermissionsManager.saveRoleToDatabase(extended);
        return book.text(MSG_GRANT_SUCCESS, role.getName(), permission);
    }

    private static String revoke(CommandBook book, CommandContext context) {
        if (context.length() != 3) {
            return book.usage(COMMAND);
        }
        String name = context.getString(1, "").strip();
        String permission = context.getString(2, "");
        if (!RoleGraph.isValidPermissionNode(permission)) {
            return book.usage(COMMAND);
        }
        Role role = RoleGraph.find(Roles.getRoles(), name);
        if (role == null) {
            return book.text(MSG_NOT_FOUND, name);
        }
        String blocked = editingBlocked(book, context, role);
        if (blocked != null) {
            return blocked;
        }
        if (!(role instanceof ExtendedRole extended)) {
            return book.text(MSG_EXTENDED_REQUIRED, role.getName());
        }
        if (!extended.removePermission(permission)) {
            return book.text(MSG_REVOKE_MISSING, role.getName(), permission);
        }
        PermissionsManager.saveRoleToDatabase(extended);
        return book.text(MSG_REVOKE_SUCCESS, role.getName(), permission);
    }

    private static String parent(CommandBook book, CommandContext context) {
        if (context.length() != 4) {
            return book.usage(COMMAND);
        }
        String action = context.getString(2, "").strip().toLowerCase(Locale.ROOT);
        if (!"add".equals(action) && !"remove".equals(action)) {
            return book.usage(COMMAND);
        }
        Role role = RoleGraph.find(Roles.getRoles(), context.getString(1, ""));
        if (role == null) {
            return book.text(MSG_NOT_FOUND, context.getString(1, "").strip());
        }
        String blocked = editingBlocked(book, context, role);
        if (blocked != null) {
            return blocked;
        }
        if (!(role instanceof ExtendedRole extended)) {
            return book.text(MSG_EXTENDED_REQUIRED, role.getName());
        }
        String parentName = context.getString(3, "").strip();
        if ("add".equals(action)) {
            return addParent(book, context, extended, parentName);
        }
        if (!extended.removeParent(parentName)) {
            return book.text(MSG_PARENT_MISSING, role.getName(), parentName);
        }
        PermissionsManager.saveRoleToDatabase(extended);
        return book.text(MSG_PARENT_REMOVED, role.getName(), parentName);
    }

    private static String addParent(CommandBook book, CommandContext context, ExtendedRole role, String parentName) {
        Role parent = RoleGraph.find(Roles.getRoles(), parentName);
        if (parent == null) {
            return book.text(MSG_PARENT_NOT_FOUND, parentName);
        }
        if (!context.source().isConsole() && !RoleGraph.isUsableParent(parent, RoleGraph.defaultRoles())) {
            return book.text(PermissionsManager.isImmutableRole(parent.getName())
                    ? MSG_IMMUTABLE : MSG_READ_ONLY, parent.getName());
        }
        if (role.getName().equalsIgnoreCase(parent.getName())) {
            return book.text(MSG_PARENT_SELF);
        }
        if (RoleGraph.createsCycle(role, parent, Roles.getRoles())) {
            return book.text(MSG_PARENT_CYCLE, role.getName(), parent.getName());
        }
        if (!role.addParent(parent.getName())) {
            return book.text(MSG_PARENT_EXISTS, role.getName(), parent.getName());
        }
        PermissionsManager.saveRoleToDatabase(role);
        return book.text(MSG_PARENT_ADDED, role.getName(), parent.getName());
    }

    private static String set(CommandBook book, CommandContext context) {
        if (context.length() < 4) {
            return book.usage(COMMAND);
        }
        String property = context.getString(2, "").strip().toLowerCase(Locale.ROOT);
        String value = context.joinArgs(3);
        Role role = RoleGraph.find(Roles.getRoles(), context.getString(1, ""));
        if (role == null) {
            return book.text(MSG_NOT_FOUND, context.getString(1, "").strip());
        }
        String blocked = editingBlocked(book, context, role);
        if (blocked != null) {
            return blocked;
        }
        if ("color".equals(property)) {
            Optional<Color> color = RoleGraph.parseColor(value);
            if (color.isEmpty()) {
                return book.text(MSG_COLOR_INVALID, value);
            }
            role.setColor(color.get());
        } else if ("description".equals(property)) {
            role.setDescription(value);
        } else if ("prefix".equals(property) || "suffix".equals(property)) {
            if (!(role instanceof ExtendedRole extended)) {
                return book.text(MSG_EXTENDED_REQUIRED, role.getName());
            }
            if ("prefix".equals(property)) {
                extended.setPrefix(value);
            } else {
                extended.setSuffix(value);
            }
        } else {
            return book.usage(COMMAND);
        }
        PermissionsManager.saveRoleToDatabase(role);
        return book.text(MSG_SET_SUCCESS, role.getName(), property, value);
    }

    private static String meta(CommandBook book, CommandContext context) {
        if (context.length() < 3) {
            return book.usage(COMMAND);
        }
        String key = context.getString(2, "").strip();
        if (key.isEmpty()) {
            return book.usage(COMMAND);
        }
        Role role = RoleGraph.find(Roles.getRoles(), context.getString(1, ""));
        if (role == null) {
            return book.text(MSG_NOT_FOUND, context.getString(1, "").strip());
        }
        String blocked = editingBlocked(book, context, role);
        if (blocked != null) {
            return blocked;
        }
        if (!(role instanceof ExtendedRole extended)) {
            return book.text(MSG_EXTENDED_REQUIRED, role.getName());
        }
        String value = context.length() >= 4 ? context.joinArgs(3) : "";
        if (value.isEmpty()) {
            extended.setMeta(key, null);
            PermissionsManager.saveRoleToDatabase(extended);
            return book.text(MSG_META_CLEARED, role.getName(), key);
        }
        extended.setMeta(key, value);
        PermissionsManager.saveRoleToDatabase(extended);
        return book.text(MSG_META_SET, role.getName(), key, value);
    }

    private static String editingBlocked(CommandBook book, CommandContext context, Role role) {
        return editingBlocked(book, context, role, false);
    }

    private static String editingBlocked(CommandBook book, CommandContext context, Role role, boolean deleting) {
        if (PermissionsManager.isImmutableRole(role.getName())) {
            return book.text(MSG_IMMUTABLE, role.getName());
        }
        if (role.isReadOnly()) {
            return book.text(MSG_READ_ONLY, role.getName());
        }
        boolean console = context.source().isConsole();
        if (console && !deleting) {
            return null;
        }
        List<Role> defaults = RoleGraph.defaultRoles();
        if (deleting && RoleGraph.isDefaultRole(role, defaults)) {
            return book.text(MSG_DEFAULT, role.getName());
        }
        if (!console && !RoleGraph.isWritableCustom(role, defaults)) {
            return book.text(MSG_READ_ONLY, role.getName());
        }
        return null;
    }

    private static Collection<String> parents(Role role) {
        return role instanceof ExtendedRole extended ? extended.getParents() : List.of();
    }

    private static Object joined(CommandBook book, Collection<String> values) {
        if (values.isEmpty()) {
            return book.fragment(MSG_INFO_NONE);
        }
        List<String> sorted = new ArrayList<>(values);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        return String.join(", ", sorted);
    }

    private static Object metadata(CommandBook book, ExtendedRole extended) {
        if (extended == null || extended.getMetadata().isEmpty()) {
            return book.fragment(MSG_INFO_NONE);
        }
        List<String> entries = new ArrayList<>();
        extended.getMetadata().forEach((key, value) -> entries.add(key + "=" + value));
        entries.sort(String.CASE_INSENSITIVE_ORDER);
        return String.join(", ", entries);
    }
}
