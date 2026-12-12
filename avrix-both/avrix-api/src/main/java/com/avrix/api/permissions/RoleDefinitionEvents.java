package com.avrix.api.permissions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.permissions.PermissionEvents.Persistence;
import com.avrix.api.permissions.PermissionEvents.Reason;
import com.avrix.api.permissions.PermissionEvents.RoleDefinitionsChange;
import com.avrix.api.permissions.PermissionEvents.Source;
import zombie.characters.Capability;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Color;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Collects registry changes at role operation boundaries rather than at individual SQLite writes.
 */
public final class RoleDefinitionEvents {
    private static final ThreadLocal<Batch> ACTIVE = new ThreadLocal<>();
    private static volatile Snapshot lastRegistry;
    private static boolean startupReadFailed;

    private RoleDefinitionEvents() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Observes a vanilla registry operation and folds any nested saves into the outer operation.
     *
     * @param reason reason associated with the vanilla operation
     * @param action original game operation
     */
    public static void observeNative(Reason reason, Runnable action) {
        observe(Source.VANILLA, reason, Persistence.UNKNOWN, null, () -> {
            action.run();
            return true;
        });
    }

    /**
     * Observes registry initialization, including the first successful startup YAML application.
     *
     * @param action operation returning whether the database and startup configuration are ready
     */
    public static void observeStartup(BooleanSupplier action) {
        observe(Source.STARTUP, Reason.ROLES_LOADED, Persistence.UNKNOWN, null, action);
    }

    /**
     * Marks the current registry operation unsuccessful when a nested database write failed.
     */
    public static void persistenceFailed() {
        Batch batch = ACTIVE.get();
        if (batch != null) {
            batch.failed = true;
        }
    }

    static void reset() {
        lastRegistry = null;
        startupReadFailed = false;
    }

    static Source currentSource() {
        Batch batch = ACTIVE.get();
        return batch == null ? Source.VANILLA : batch.source;
    }

    static boolean isRemovingRole() {
        Batch batch = ACTIVE.get();
        return batch != null && batch.removingRole;
    }

    static boolean observe(Source source, Reason reason, Persistence persistence, String savedName,
                           BooleanSupplier action) {
        Batch parent = ACTIVE.get();
        if (parent != null) {
            boolean previous = parent.removingRole;
            Source previousSource = parent.source;
            parent.removingRole |= reason == Reason.ROLE_REMOVED;
            if (source == Source.YAML) {
                parent.source = Source.YAML;
            }
            try {
                boolean succeeded = action.getAsBoolean();
                parent.failed |= !succeeded;
                return succeeded;
            } finally {
                parent.removingRole = previous;
                parent.source = previousSource;
            }
        }

        Snapshot known = lastRegistry;
        Snapshot runtimeBefore = reason == Reason.ROLES_LOADED && known == null
                ? new Snapshot(Map.of(), Map.of()) : Snapshot.capture(known);
        Snapshot before = known != null && reason == Reason.ROLE_SAVED ? known : runtimeBefore;
        Batch batch = new Batch(source, reason == Reason.ROLE_REMOVED);
        ACTIVE.set(batch);
        boolean succeeded;
        try {
            succeeded = action.getAsBoolean();
        } finally {
            ACTIVE.remove();
        }
        boolean startup = reason == Reason.ROLES_LOADED;
        if (startup && batch.failed) {
            // Roles.init can populate the registry during database creation, before YAML is allowed to load.
            startupReadFailed = true;
        }
        boolean completed = succeeded && !batch.failed && !(startup && startupReadFailed);
        if (completed) {
            Snapshot after = Snapshot.capture(runtimeBefore);
            if (savedName != null) {
                after = before.withSavedRole(after, savedName);
                lastRegistry = after;
            } else {
                lastRegistry = known == null || reason == Reason.ROLE_SAVED || reason == Reason.ROLES_LOADED
                        ? after : after.keepUnchangedDefinitions(known, runtimeBefore);
            }
            if (EventManager.hasListeners(AvrixEvents.ROLE_DEFINITIONS_CHANGED)) {
                publish(source, reason, persistence, before, after);
            }
        }
        return completed;
    }

    private static void publish(Source source, Reason reason, Persistence persistence,
                                Snapshot before, Snapshot after) {
        Set<String> added = new HashSet<>(after.roles().keySet());
        added.removeAll(before.roles().keySet());
        Set<String> removed = new HashSet<>(before.roles().keySet());
        removed.removeAll(after.roles().keySet());
        Set<String> updated = new HashSet<>();
        after.roles().forEach((name, value) -> {
            if (!added.contains(name) && !value.equals(before.roles().get(name))) {
                updated.add(name);
            }
        });
        Set<String> defaultSlots = new HashSet<>(before.defaults().keySet());
        defaultSlots.addAll(after.defaults().keySet());
        for (String slot : defaultSlots) {
            String previous = before.defaults().get(slot);
            String current = after.defaults().get(slot);
            if (!Objects.equals(previous, current)) {
                if (previous != null && !removed.contains(previous)) {
                    updated.add(previous);
                }
                if (current != null && !added.contains(current)) {
                    updated.add(current);
                }
            }
        }
        if (!added.isEmpty() || !updated.isEmpty() || !removed.isEmpty()) {
            EventManager.publish(AvrixEvents.ROLE_DEFINITIONS_CHANGED,
                    new RoleDefinitionsChange(source, reason, added, updated, removed, persistence));
        }
    }

    private record Snapshot(Map<String, Definition> roles, Map<String, String> defaults) {
        private static Snapshot capture(Snapshot previous) {
            Map<String, Definition> definitions = new HashMap<>();
            for (Role role : Roles.getRoles()) {
                Definition cached = previous == null ? null : previous.roles().get(role.getName());
                definitions.put(role.getName(), cached != null && cached.matches(role) ? cached : Definition.of(role));
            }
            Map<String, String> defaults = new HashMap<>();
            registerDefault(defaults, "banned", Roles.getDefaultForBanned());
            registerDefault(defaults, "newUser", Roles.getDefaultForNewUser());
            registerDefault(defaults, "user", Roles.getDefaultForUser());
            registerDefault(defaults, "priorityUser", Roles.getDefaultForPriorityUser());
            registerDefault(defaults, "observer", Roles.getDefaultForObserver());
            registerDefault(defaults, "gm", Roles.getDefaultForGM());
            registerDefault(defaults, "overseer", Roles.getDefaultForOverseer());
            registerDefault(defaults, "moderator", Roles.getDefaultForModerator());
            registerDefault(defaults, "admin", Roles.getDefaultForAdmin());
            return new Snapshot(definitions, defaults);
        }

        private static void registerDefault(Map<String, String> defaults, String slot, Role role) {
            if (role != null) {
                defaults.put(slot, role.getName());
            }
        }

        private Snapshot withSavedRole(Snapshot after, String name) {
            Definition role = after.roles().get(name);
            if (role == null) {
                return this;
            }
            Map<String, Definition> definitions = new HashMap<>(roles);
            definitions.put(name, role);
            return new Snapshot(definitions, defaults);
        }

        private Snapshot keepUnchangedDefinitions(Snapshot known, Snapshot before) {
            Map<String, Definition> definitions = new HashMap<>();
            roles.forEach((name, value) -> definitions.put(name, value.equals(before.roles().get(name))
                    ? known.roles().getOrDefault(name, value) : value));
            return new Snapshot(definitions, defaults);
        }
    }

    private record Definition(String description, List<Float> color, int position, boolean readOnly,
                              Set<Capability> capabilities, String prefix, String suffix, Set<String> permissions,
                              List<String> parents, Map<String, String> metadata) {
        private static Definition of(Role role) {
            Color color = role.getColor();
            List<Float> rgba = color == null ? List.of() : List.of(color.r, color.g, color.b, color.a);
            Set<Capability> capabilities = Set.copyOf(role.getCapabilities());
            if (role instanceof ExtendedRole extended) {
                return new Definition(role.getDescription(), rgba, role.getPosition(), role.isReadOnly(), capabilities,
                        extended.getPrefix(), extended.getSuffix(), extended.getPermissions(),
                        extended.parentsInDefinitionOrder(), extended.getMetadata());
            }
            return new Definition(role.getDescription(), rgba, role.getPosition(), role.isReadOnly(), capabilities,
                    "", "", Set.of(), List.of(), Map.of());
        }

        private boolean matches(Role role) {
            Color actual = role.getColor();
            boolean sameColor = actual == null ? color.isEmpty() : !color.isEmpty()
                    && Float.compare(actual.r, color.get(0)) == 0 && Float.compare(actual.g, color.get(1)) == 0
                    && Float.compare(actual.b, color.get(2)) == 0 && Float.compare(actual.a, color.get(3)) == 0;
            if (!sameColor || position != role.getPosition() || readOnly != role.isReadOnly()
                    || !Objects.equals(description, role.getDescription())
                    || !capabilities.equals(role.getCapabilities())) {
                return false;
            }
            if (role instanceof ExtendedRole extended) {
                return prefix.equals(extended.getPrefix()) && suffix.equals(extended.getSuffix())
                        && extended.matchesDefinition(permissions, parents, metadata);
            }
            return prefix.isEmpty() && suffix.isEmpty() && permissions.isEmpty() && parents.isEmpty()
                    && metadata.isEmpty();
        }
    }

    private static final class Batch {
        private Source source;
        private boolean removingRole;
        private boolean failed;

        private Batch(Source source, boolean removingRole) {
            this.source = source;
            this.removingRole = removingRole;
        }
    }
}
