package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.network.PacketTypes;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Thread-safe registry of interaction handlers for citizen NPCs.
 * <p>
 * A handler can be registered for a specific citizen NPC and packet type pair, or as a common
 * fallback for a packet type. A specific registration takes precedence over a common one for the
 * same packet type. Ownership is tracked by object identity, handler callbacks are never invoked
 * while the registry lock is held, and exceptions thrown by handlers are logged and reported as
 * unhandled.
 */
public final class InteractionRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger(InteractionRegistry.class);

    private final Object lock = new Object();
    private final Map<InteractionKey, Registration> specific = new HashMap<>();
    private final Map<PacketTypes.PacketType, Registration> common = new HashMap<>();

    /**
     * Creates an empty interaction registry.
     */
    public InteractionRegistry() {
    }

    /**
     * Registers a common handler for a packet type used when no specific NPC handler is present.
     *
     * @param owner object that owns the registration, compared by identity
     * @param type packet type handled by the callback
     * @param handler callback invoked for matching interactions
     * @throws NullPointerException if owner, type, or handler is null
     * @throws IllegalStateException if a common handler is already registered for the packet type
     */
    public void register(Object owner, PacketTypes.PacketType type, InteractionHandler handler) {
        registerCommon(owner, type, handler);
    }

    /**
     * Registers a handler for a specific citizen NPC and packet type pair.
     * <p>
     * When npcId is null, this method behaves like
     * {@link #register(Object, PacketTypes.PacketType, InteractionHandler)} and registers a common
     * handler for the packet type.
     *
     * @param owner object that owns the registration, compared by identity
     * @param npcId unique identifier of the citizen NPC, or null for a common packet type handler
     * @param type packet type handled by the callback
     * @param handler callback invoked for matching interactions
     * @throws NullPointerException if owner, type, or handler is null
     * @throws IllegalStateException if a handler is already registered for the target key
     */
    public void register(Object owner, UUID npcId, PacketTypes.PacketType type,
                         InteractionHandler handler) {
        if (npcId == null) {
            registerCommon(owner, type, handler);
            return;
        }
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(handler, "handler");
        synchronized (lock) {
            InteractionKey key = new InteractionKey(npcId, type);
            if (specific.containsKey(key)) {
                throw new IllegalStateException(
                        "Interaction handler already registered for NPC " + npcId
                                + " and packet " + type);
            }
            specific.put(key, new Registration(owner, handler));
        }
    }

    /**
     * Removes every specific and common handler owned by the given object.
     *
     * @param owner object whose registrations are removed, compared by identity
     * @throws NullPointerException if owner is null
     */
    public void unregisterAll(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (lock) {
            specific.values().removeIf(registration -> registration.owner == owner);
            common.values().removeIf(registration -> registration.owner == owner);
        }
    }

    /**
     * Removes all specific and common handlers from the registry.
     */
    public void clear() {
        synchronized (lock) {
            specific.clear();
            common.clear();
        }
    }

    /**
     * Dispatches an interaction to the matching specific handler or common fallback.
     * <p>
     * The handler is selected under the registry lock and invoked without holding it. A missing
     * handler, a handler returning {@code false}, or a handler throwing a runtime exception
     * results in {@code false}. A handler returning {@code true} means the interaction has already
     * been handled.
     *
     * @param interaction immutable interaction to dispatch, may be null
     * @return true when a handler reported the interaction as handled, false otherwise
     */
    public boolean dispatch(CitizenInteraction interaction) {
        if (interaction == null) {
            return false;
        }
        Citizen npc = interaction.npc();
        return dispatchTo(npc.id(), interaction.type(), interaction);
    }

    /**
     * Checks whether a specific or common handler exists for the given NPC and packet type.
     *
     * @param npcId unique identifier of the citizen NPC, or null to check only common handlers
     * @param type packet type to check, may be null
     * @return true when a matching handler is registered, false otherwise
     */
    public boolean hasHandler(UUID npcId, PacketTypes.PacketType type) {
        if (type == null) {
            return false;
        }
        synchronized (lock) {
            if (npcId != null && specific.containsKey(new InteractionKey(npcId, type))) {
                return true;
            }
            return common.containsKey(type);
        }
    }

    private void registerCommon(Object owner, PacketTypes.PacketType type,
                                InteractionHandler handler) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(handler, "handler");
        synchronized (lock) {
            if (common.containsKey(type)) {
                throw new IllegalStateException(
                        "Common interaction handler already registered for packet " + type);
            }
            common.put(type, new Registration(owner, handler));
        }
    }

    boolean dispatchTo(UUID npcId, PacketTypes.PacketType type, CitizenInteraction interaction) {
        if (npcId == null || type == null) {
            return false;
        }
        InteractionHandler handler;
        synchronized (lock) {
            Registration registration = specific.get(new InteractionKey(npcId, type));
            if (registration == null) {
                registration = common.get(type);
            }
            if (registration == null) {
                return false;
            }
            handler = registration.handler;
        }
        try {
            return handler.handle(interaction);
        } catch (RuntimeException e) {
            LOGGER.error("Interaction handler failed for citizen {} and packet {}", npcId, type,
                    e);
            return false;
        }
    }

    private record InteractionKey(UUID npcId, PacketTypes.PacketType type) {
    }

    private static final class Registration {
        private final Object owner;
        private final InteractionHandler handler;

        private Registration(Object owner, InteractionHandler handler) {
            this.owner = owner;
            this.handler = handler;
        }
    }
}
