package io.github.brov3r.citizens;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.config.ConfigManager;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.core.ServiceManager;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.citizens.api.CitizenInteraction;
import io.github.brov3r.citizens.api.CitizensApi;
import io.github.brov3r.citizens.api.CitizensApiImpl;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.api.DialogueRegistry;
import io.github.brov3r.citizens.api.InteractionRegistry;
import io.github.brov3r.citizens.command.NpcCommand;
import io.github.brov3r.citizens.command.TalkCommand;
import io.github.brov3r.citizens.dialogue.DialogueService;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import io.github.brov3r.citizens.npc.CitizenStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.PacketTypes;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Server plugin entrypoint that owns the Citizens lifecycle and its active NPC service.
 */
public final class Main implements Plugin {

    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);
    private static final String DATABASE_NAME = "citizens";

    private static volatile CitizenService service;
    private static volatile DialogueService dialogueService;
    private static volatile InteractionRegistry interactionRegistry;
    private static volatile ConfigurationNode root;

    private final Object lock = new Object();
    private final DialogueRegistry dialogues = new DialogueRegistry();
    private final CitizensApi api = new CitizensApiImpl(() -> service, dialogues, () -> dialogueService);
    private PluginData pluginData;
    private boolean closing;
    private boolean started;
    private boolean shutdownComplete;

    /**
     * Creates the plugin entrypoint and shares the API interaction registry with static routing.
     */
    public Main() {
        interactionRegistry = api.interactions();
    }

    /**
     * Initializes the plugin, registers its listeners and command, and logs its version.
     *
     * @param pluginData plugin metadata and archive access
     * @throws NullPointerException if pluginData is null
     */
    @Override
    public void onInitialize(PluginData pluginData) {
        Objects.requireNonNull(pluginData, "pluginData");
        synchronized (lock) {
            if (closing) {
                LOGGER.warn("Citizens plugin initialization ignored because shutdown has already started");
                return;
            }
        }
        ConfigurationNode loadedRoot;
        try {
            loadedRoot = ConfigManager.loadDefaultConfig(pluginData).get();
        } catch (RuntimeException e) {
            LOGGER.error("Failed to load Citizens configuration", e);
            return;
        }
        synchronized (lock) {
            if (closing) {
                LOGGER.warn("Citizens plugin initialization ignored because shutdown has already started");
                unloadConfigSafely(pluginData);
                return;
            }
            this.pluginData = pluginData;
            root = loadedRoot;
        }
        try {
            ServiceManager.register(CitizensApi.class, api);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to register Citizens API service", e);
        }
        EventManager.register(this, this);
        CommandManager.register(this, new NpcCommand(() -> service));
        CommandManager.register(this, new TalkCommand());
        LOGGER.info("Citizens plugin [{}] v{} initialized",
                pluginData.id(), pluginData.metadata().version());
    }

    /**
     * Captures the current world on the game thread and starts loading persisted citizens asynchronously.
     */
    @SubscribeEvent("OnServerStarted")
    private void onServerStarted() {
        PluginData data;
        String world;
        int resetId;
        synchronized (lock) {
            if (closing) {
                LOGGER.warn("Ignoring OnServerStarted because Citizens is shutting down");
                return;
            }
            if (started) {
                LOGGER.debug("Ignoring duplicate OnServerStarted event");
                return;
            }
            if (pluginData == null) {
                LOGGER.warn("Ignoring OnServerStarted before Citizens initialization");
                return;
            }
            started = true;
            data = pluginData;
            world = Core.gameSaveWorld();
            resetId = GameServer.resetId;
        }
        LOGGER.info("Loading citizens for world '{}' (reset id {})", world, resetId);
        try {
            CompletableFuture.supplyAsync(() -> openAndLoad(data, world, resetId), Thread::startVirtualThread)
                    .whenComplete((loaded, failure) -> onLoadCompleted(data, world, loaded, failure));
        } catch (RuntimeException e) {
            LOGGER.error("Failed to start loading citizens for world '{}'", world, e);
            synchronized (lock) {
                if (!closing) {
                    started = false;
                }
            }
        }
    }

    /**
     * Reserves NPC identifiers for a newly connected client when citizens are available.
     *
     * @param connection admitted client connection
     */
    @SubscribeEvent(AvrixEvents.CLIENT_CONNECT)
    private void onClientConnect(UdpConnection connection) {
        CitizenService current = service;
        if (current == null) {
            return;
        }
        try {
            current.reserve(connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to reserve citizens for a connected client", e);
        }
    }

    /**
     * Releases dialogue sessions for a client connection that is being cleaned up.
     *
     * @param connection disconnected client connection
     */
    @SubscribeEvent(AvrixEvents.CLIENT_DISCONNECT)
    private void onClientDisconnect(UdpConnection connection) {
        DialogueService current = dialogueService;
        if (current == null || connection == null) {
            return;
        }
        try {
            current.disconnect(connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to release citizen dialogue session for a disconnected client", e);
        }
    }

    /**
     * Closes the active citizen service while its database is still open.
     */
    @SubscribeEvent(AvrixEvents.SERVER_STOPPING)
    private void onServerStopping() {
        shutdownService();
    }

    /**
     * Forwards a player data request for an identifier that is not a real player to the active citizen service.
     *
     * @param id requested player identifier
     * @param connection client connection that sent the request
     */
    public static void handlePlayerDataRequest(short id, UdpConnection connection) {
        if (GameServer.IDToPlayerMap.get(Short.valueOf(id)) != null) {
            return;
        }
        CitizenService current = service;
        if (current == null) {
            return;
        }
        try {
            current.request(id, connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to handle player data request for id {}", id, e);
        }
    }

    /**
     * Resolves an active visible citizen NPC by its temporary online identifier for a connection.
     *
     * @param id temporary online identifier of the citizen
     * @param connection client connection whose visibility scope is checked
     * @return visible citizen player, or {@code null} when citizens are unavailable or the citizen is not visible
     */
    public static IsoPlayer visiblePlayer(short id, UdpConnection connection) {
        CitizenService current = service;
        if (current == null || connection == null || id < 0) {
            return null;
        }
        try {
            return current.visiblePlayer(id, connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to resolve visible citizen for id {}", id, e);
            return null;
        }
    }

    /**
     * Resolves an active visible citizen snapshot by its temporary online identifier for a connection.
     *
     * @param id         temporary online identifier of the citizen
     * @param connection client connection whose visibility scope is checked
     * @return visible citizen, or {@code null} when citizens are unavailable or the citizen is not visible
     */
    public static Citizen visibleCitizen(short id, UdpConnection connection) {
        CitizenService current = service;
        if (current == null || connection == null || id < 0) {
            return null;
        }
        try {
            return current.findVisibleByOnlineId(id, connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to resolve visible citizen for id {}", id, e);
            return null;
        }
    }

    /**
     * Checks whether an interaction handler is registered for the given citizen and packet type.
     *
     * @param npcId identifier of the targeted citizen, may be null
     * @param type  incoming packet type, may be null
     * @return true when a matching handler is registered, false otherwise
     */
    public static boolean hasInteractionHandler(UUID npcId, PacketTypes.PacketType type) {
        InteractionRegistry current = interactionRegistry;
        return current != null && current.hasHandler(npcId, type);
    }

    /**
     * Dispatches a validated citizen interaction to the shared API registry.
     *
     * @param interaction immutable interaction to dispatch, may be null
     * @return true when a registered handler reported the interaction as handled, false otherwise
     */
    public static boolean dispatchInteraction(CitizenInteraction interaction) {
        InteractionRegistry current = interactionRegistry;
        return current != null && current.dispatch(interaction);
    }

    /**
     * Reads the current dialogue interaction range from the active dialogue service.
     *
     * @return configured range in tiles between 1 and 20, or 0 when dialogue is unavailable
     */
    public static int dialogueRange() {
        DialogueService current = dialogueService;
        if (current == null) {
            return 0;
        }
        try {
            return current.range();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to read dialogue range from Citizens dialogue service", e);
            return 0;
        }
    }

    /**
     * Forwards a real player hit against another player to the active citizen service.
     *
     * @param attacker player that performed the hit
     * @param target player that received the hit
     * @param connection client connection associated with the attacker
     */
    public static void playerHit(IsoPlayer attacker, IsoPlayer target, UdpConnection connection) {
        CitizenService current = service;
        if (current == null || attacker == null || target == null || connection == null) {
            return;
        }
        try {
            current.playerHit(attacker, target, connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to handle citizen player hit", e);
        }
    }

    /**
     * Forwards a zombie attack targeting a citizen NPC to the active citizen service.
     *
     * @param zombie attacking zombie
     * @param targetId temporary online identifier of the attacked citizen
     */
    public static void zombieAttack(IsoZombie zombie, short targetId) {
        CitizenService current = service;
        if (current == null || zombie == null || targetId < 0) {
            return;
        }
        try {
            current.zombieAttack(zombie, targetId);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to handle citizen zombie attack for id {}", targetId, e);
        }
    }

    /**
     * Forwards a zombie targeting observation for a citizen NPC to the active citizen service.
     *
     * @param zombie attacking or observing zombie
     * @param targetId temporary online identifier of the observed citizen
     */
    public static void zombieObservation(IsoZombie zombie, short targetId) {
        CitizenService current = service;
        if (current == null || zombie == null || targetId < 0) {
            return;
        }
        try {
            current.zombieObservation(zombie, targetId);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to handle citizen zombie observation for id {}", targetId, e);
        }
    }

    /**
     * Checks whether chat text is a reserved dialogue form starting with {@code #} followed by a
     * digit or {@code >}, ignoring leading whitespace.
     *
     * @param text chat text to inspect, may be null
     * @return true when the text is reserved for citizen dialogue
     */
    public static boolean isReservedDialogueInput(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.stripLeading();
        if (trimmed.length() < 2 || trimmed.charAt(0) != '#') {
            return false;
        }
        char marker = trimmed.charAt(1);
        return marker == '>' || (marker >= '0' && marker <= '9');
    }

    /**
     * Forwards a local say message from a real player to the active dialogue service.
     *
     * @param connection client connection that sent the message
     * @param player real player resolved on that connection
     * @param message processed chat text
     * @return true when the message was consumed and must not be broadcast
     */
    public static boolean chat(UdpConnection connection, IsoPlayer player, String message) {
        boolean reserved = isReservedDialogueInput(message);
        DialogueService current = dialogueService;
        if (connection == null || player == null || message == null || current == null) {
            return reserved;
        }
        try {
            return current.chat(connection, player, message) || reserved;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to route citizen dialogue chat", e);
            return true;
        }
    }

    /**
     * Forwards a radio transmission to the active dialogue service.
     *
     * @param connection client connection that sent the transmission
     * @param message transmitted radio text
     * @return true when the transmission was consumed and must be suppressed
     */
    public static boolean radio(UdpConnection connection, String message) {
        boolean reserved = isReservedDialogueInput(message);
        DialogueService current = dialogueService;
        if (connection == null || message == null || current == null) {
            return reserved;
        }
        try {
            return current.radio(connection, message) || reserved;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to route citizen dialogue radio transmission", e);
            return true;
        }
    }

    /**
     * Processes a talk command through the active dialogue service and returns its private response.
     *
     * @param connection client connection that issued the command
     * @param player real player that issued the command
     * @param args command arguments after {@code /talk}
     * @return private command response
     */
    public static String command(UdpConnection connection, IsoPlayer player, String args) {
        DialogueService current = dialogueService;
        if (current == null || connection == null || player == null) {
            return "Citizens is not ready.";
        }
        try {
            return current.command(connection, player, args == null ? "" : args);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to route citizen dialogue command", e);
            return "Citizen dialogue is unavailable.";
        }
    }

    /**
     * Releases all Citizens resources owned by this plugin.
     */
    @Override
    public void onShutdown() {
        PluginData data = null;
        synchronized (lock) {
            if (shutdownComplete) {
                return;
            }
            shutdownComplete = true;
            closing = true;
            data = pluginData;
            pluginData = null;
            root = null;
        }
        shutdownService();
        try {
            api.dialogues().clear();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear Citizens dialogue extensions", e);
        }
        try {
            api.routines().clear();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear Citizens routine extensions", e);
        }
        try {
            api.interactions().clear();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear Citizens interaction handlers", e);
        }
        try {
            if (ServiceManager.find(CitizensApi.class).orElse(null) == api) {
                ServiceManager.unregister(CitizensApi.class);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to unregister Citizens API service", e);
        }
        try {
            Scheduler.get().cancelAll(this);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to cancel scheduled Citizens tasks", e);
        }
        try {
            EventManager.unregisterAll(this);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to unregister Citizens event listeners", e);
        }
        try {
            CommandManager.unregisterAll(this);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to unregister Citizens commands", e);
        }
        if (data != null) {
            closeDatabasesSafely(data);
            unloadConfigSafely(data);
        }
        LOGGER.info("Citizens plugin shut down");
    }

    private LoadedCitizens openAndLoad(PluginData data, String world, int resetId) {
        if (isClosing()) {
            return null;
        }
        try {
            SqliteDatabase database = Databases.open(data, DATABASE_NAME);
            if (isClosing()) {
                closeDatabasesSafely(data);
                return null;
            }
            CitizenStore store = new CitizenStore(database, world, resetId);
            List<Citizen> loaded = store.load().join();
            if (isClosing()) {
                closeDatabasesSafely(data);
                return null;
            }
            return new LoadedCitizens(store, loaded);
        } catch (RuntimeException e) {
            if (isClosing()) {
                LOGGER.debug("Citizens loading aborted for world '{}' during shutdown", world, e);
                closeDatabasesSafely(data);
                return null;
            }
            throw e;
        }
    }

    private void onLoadCompleted(PluginData data, String world, LoadedCitizens loaded, Throwable failure) {
        if (failure != null) {
            Throwable cause = unwrapCompletion(failure);
            boolean closingNow;
            synchronized (lock) {
                closingNow = closing;
                if (!closingNow) {
                    started = false;
                }
            }
            if (closingNow) {
                LOGGER.debug("Citizens loading failed for world '{}' during shutdown", world, cause);
            } else {
                LOGGER.error("Failed to load citizens for world '{}'", world, cause);
            }
            closeDatabasesSafely(data);
            return;
        }
        if (loaded == null) {
            return;
        }
        schedulePublication(data, world, loaded);
    }

    private void schedulePublication(PluginData data, String world, LoadedCitizens loaded) {
        boolean scheduled = false;
        synchronized (lock) {
            if (!closing) {
                try {
                    Scheduler.get().runNextTick(this, () -> publishLoaded(data, world, loaded));
                    scheduled = true;
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to schedule citizens publication for world '{}'", world, e);
                }
            }
        }
        if (!scheduled) {
            LOGGER.debug("Discarding loaded citizens for world '{}' because Citizens is closing", world);
            closeDatabasesSafely(data);
        }
    }

    private void publishLoaded(PluginData data, String world, LoadedCitizens loaded) {
        CitizenService published = null;
        CitizenService failedService = null;
        DialogueService failedDialogue = null;
        boolean cleanup = false;
        synchronized (lock) {
            if (closing) {
                cleanup = true;
            } else if (service != null) {
                LOGGER.warn("Ignoring duplicate citizens service for world '{}'", world);
                return;
            } else {
                CitizenService candidate = null;
                DialogueService candidateDialogue = null;
                try {
                    ConfigurationNode currentRoot = root;
                    DialogueService[] dialogueHolder = new DialogueService[1];
                    candidate = new CitizenService(loaded.store(), loaded.citizens(), currentRoot,
                            api.routines(), id -> {
                                DialogueService current = dialogueHolder[0];
                                return current != null && current.talking(id);
                            }, (player, npc) -> {
                                DialogueService current = dialogueHolder[0];
                                return current != null && current.greet(player, npc);
                            });
                    candidateDialogue = new DialogueService(dialogues, candidate, currentRoot);
                    dialogueHolder[0] = candidateDialogue;
                    EventManager.register(this, candidate);
                    Scheduler.get().runRepeatingOnTick(this, Duration.ZERO, Duration.ofMillis(50), this::tick);
                    service = candidate;
                    dialogueService = candidateDialogue;
                    published = candidate;
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to publish citizens service for world '{}'", world, e);
                    failedDialogue = candidateDialogue;
                    failedService = candidate;
                    cleanup = true;
                }
            }
        }
        if (published != null) {
            LOGGER.info("Citizens ready: {} citizen(s) loaded for world '{}'",
                    loaded.citizens().size(), world);
            try {
                EventManager.publish(CitizensEvents.READY, api);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to publish Citizens ready event for world '{}'", world, e);
            }
            return;
        }
        closeDialogueQuietly(failedDialogue);
        closeServiceQuietly(failedService);
        if (cleanup) {
            closeDatabasesSafely(data);
        }
    }

    private void tick() {
        CitizenService current = service;
        if (current != null) {
            try {
                current.tick();
            } catch (RuntimeException e) {
                LOGGER.error("Citizens tick failed", e);
            }
        }
        DialogueService currentDialogue = dialogueService;
        if (currentDialogue != null) {
            try {
                currentDialogue.tick();
            } catch (RuntimeException e) {
                LOGGER.error("Citizens dialogue tick failed", e);
            }
        }
    }

    private void shutdownService() {
        DialogueService currentDialogue;
        CitizenService current;
        synchronized (lock) {
            closing = true;
            currentDialogue = dialogueService;
            dialogueService = null;
            current = service;
            service = null;
        }
        closeDialogueQuietly(currentDialogue);
        closeServiceQuietly(current);
    }

    private boolean isClosing() {
        synchronized (lock) {
            return closing;
        }
    }

    private static Throwable unwrapCompletion(Throwable failure) {
        Throwable current = failure;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static void closeServiceQuietly(CitizenService target) {
        if (target == null) {
            return;
        }
        try {
            target.close();
        } catch (RuntimeException e) {
            LOGGER.error("Failed to close citizens service", e);
        }
    }

    private static void closeDialogueQuietly(DialogueService target) {
        if (target == null) {
            return;
        }
        try {
            target.close();
        } catch (RuntimeException e) {
            LOGGER.error("Failed to close citizens dialogue service", e);
        }
    }

    private static void closeDatabasesSafely(PluginData data) {
        try {
            Databases.closeAll(data);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to close the Citizens database", e);
        }
    }

    private static void unloadConfigSafely(PluginData data) {
        try {
            ConfigManager.unload(data);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to unload Citizens configuration", e);
        }
    }

    /**
     * Loaded citizens together with the store that owns their persistence.
     *
     * @param store persistence store for the loaded world
     * @param citizens citizens loaded from the store
     */
    private record LoadedCitizens(CitizenStore store, List<Citizen> citizens) {
    }
}
