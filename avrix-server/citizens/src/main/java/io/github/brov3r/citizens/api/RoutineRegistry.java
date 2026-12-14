package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Thread-safe registry of routine conditions and actions for citizen behavior extensions.
 * <p>
 * Routine identifiers must be namespaced and lower-case, for example {@code example:guard}.
 * Ownership is tracked by object identity, and an identifier, condition, or action cannot be
 * replaced while it is registered; identifiers owned by another object cannot be claimed. Owner
 * callbacks are never invoked while the registry lock is held, and callback failures are logged
 * and reported as {@code false}.
 */
public final class RoutineRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger(RoutineRegistry.class);
    private static final Pattern ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]*:[a-z0-9][a-z0-9._-]*");

    private final Object lock = new Object();
    private final Map<String, Entry> entries = new HashMap<>();

    /**
     * Creates an empty routine registry.
     */
    public RoutineRegistry() {
    }

    /**
     * Registers a condition for a namespaced lower-case routine identifier.
     *
     * @param owner object that owns the registration, compared by identity
     * @param id namespaced lower-case routine identifier, for example {@code example:guard}
     * @param condition predicate deciding whether a citizen satisfies the routine condition
     * @throws NullPointerException if owner, id, or condition is null
     * @throws IllegalArgumentException if the identifier is not namespaced lower-case
     * @throws IllegalStateException if the identifier is owned by another object or already has a
     *                               registered condition
     */
    public void registerCondition(Object owner, String id, Predicate<Citizen> condition) {
        Objects.requireNonNull(owner, "owner");
        String validId = requireValidId(id);
        Objects.requireNonNull(condition, "condition");
        synchronized (lock) {
            Entry entry = entries.get(validId);
            if (entry == null) {
                Entry created = new Entry(owner);
                created.condition = condition;
                entries.put(validId, created);
                return;
            }
            requireOwned(entry, owner, validId);
            if (entry.condition != null) {
                throw new IllegalStateException("Routine condition already registered: " + validId);
            }
            entry.condition = condition;
        }
    }

    /**
     * Registers an action for a namespaced lower-case routine identifier.
     *
     * @param owner object that owns the registration, compared by identity
     * @param id namespaced lower-case routine identifier, for example {@code example:guard}
     * @param action predicate executed for the routine action and reporting whether it succeeded
     * @throws NullPointerException if owner, id, or action is null
     * @throws IllegalArgumentException if the identifier is not namespaced lower-case
     * @throws IllegalStateException if the identifier is owned by another object or already has a
     *                               registered action
     */
    public void registerAction(Object owner, String id, Predicate<Citizen> action) {
        Objects.requireNonNull(owner, "owner");
        String validId = requireValidId(id);
        Objects.requireNonNull(action, "action");
        synchronized (lock) {
            Entry entry = entries.get(validId);
            if (entry == null) {
                Entry created = new Entry(owner);
                created.action = action;
                entries.put(validId, created);
                return;
            }
            requireOwned(entry, owner, validId);
            if (entry.action != null) {
                throw new IllegalStateException("Routine action already registered: " + validId);
            }
            entry.action = action;
        }
    }

    /**
     * Evaluates the condition registered for a routine identifier.
     * <p>
     * The condition is selected under the registry lock and invoked without holding it. An unknown
     * identifier or missing condition, a null citizen, or a condition throwing a runtime exception
     * results in {@code false}.
     *
     * @param id routine identifier to evaluate, may be null or invalid
     * @param npc citizen passed to the condition predicate, may be null
     * @return true when the registered condition accepts the citizen, false otherwise
     */
    public boolean test(String id, Citizen npc) {
        Predicate<Citizen> condition = condition(id);
        if (condition == null || npc == null) {
            return false;
        }
        try {
            return condition.test(npc);
        } catch (RuntimeException e) {
            LOGGER.error("Routine condition failed: {}", id, e);
            return false;
        }
    }

    /**
     * Executes the action registered for a routine identifier.
     * <p>
     * The action is selected under the registry lock and invoked without holding it. An unknown
     * identifier or missing action, a null citizen, or an action throwing a runtime exception
     * results in {@code false}.
     *
     * @param id routine identifier to execute, may be null or invalid
     * @param npc citizen passed to the action predicate, may be null
     * @return true when the registered action reported success, false otherwise
     */
    public boolean execute(String id, Citizen npc) {
        Predicate<Citizen> action = action(id);
        if (action == null || npc == null) {
            return false;
        }
        try {
            return action.test(npc);
        } catch (RuntimeException e) {
            LOGGER.error("Routine action failed: {}", id, e);
            return false;
        }
    }

    /**
     * Removes every condition and action owned by the given object.
     *
     * @param owner object whose registrations are removed, compared by identity
     * @throws NullPointerException if owner is null
     */
    public void unregisterAll(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (lock) {
            entries.values().removeIf(entry -> entry.owner == owner);
        }
    }

    /**
     * Removes all routine conditions and actions from the registry.
     */
    public void clear() {
        synchronized (lock) {
            entries.clear();
        }
    }

    private Predicate<Citizen> condition(String id) {
        if (!isValidId(id)) {
            return null;
        }
        synchronized (lock) {
            Entry entry = entries.get(id);
            return entry == null ? null : entry.condition;
        }
    }

    private Predicate<Citizen> action(String id) {
        if (!isValidId(id)) {
            return null;
        }
        synchronized (lock) {
            Entry entry = entries.get(id);
            return entry == null ? null : entry.action;
        }
    }

    private static void requireOwned(Entry entry, Object owner, String id) {
        if (entry.owner != owner) {
            throw new IllegalStateException("Routine identifier is owned by another owner: " + id);
        }
    }

    private static boolean isValidId(String id) {
        return id != null && ID_PATTERN.matcher(id).matches();
    }

    private static String requireValidId(String id) {
        Objects.requireNonNull(id, "id");
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "Routine identifier must be namespaced and lower-case: " + id);
        }
        return id;
    }

    private static final class Entry {
        private final Object owner;
        private Predicate<Citizen> condition;
        private Predicate<Citizen> action;

        private Entry(Object owner) {
            this.owner = owner;
        }
    }
}
