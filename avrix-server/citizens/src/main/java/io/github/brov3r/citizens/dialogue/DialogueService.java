package io.github.brov3r.citizens.dialogue;

import com.avrix.api.events.EventManager;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.api.DialogueContext;
import io.github.brov3r.citizens.api.DialoguePage;
import io.github.brov3r.citizens.api.DialogueProvider;
import io.github.brov3r.citizens.api.DialogueRegistry;
import io.github.brov3r.citizens.network.CitizenNames;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.chat.ChatServer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Coordinates private citizen dialogues for chat, radio, commands and interaction events.
 * <p>
 * Public chat and radio classification happens synchronously without invoking dialogue providers.
 * Provider calls and private delivery run only from {@link #tick()} or direct commands, and every
 * session is bound to the exact connection, player object and citizen identifier. Each participant
 * has at most one pending action bound to the page identity observed during classification.
 */
public final class DialogueService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DialogueService.class);
    private static final String DEFAULT_DIALOGUE_ID = "citizens:default";
    private static final Object BUILTIN_OWNER = new Object();
    private static final int PLAYER_SLOTS = 4;
    private static final int MAX_PENDING_PER_TICK = 32;
    private static final int MAX_VALIDATIONS_PER_TICK = 16;
    private static final int DEFAULT_RANGE = 4;
    private static final int MIN_RANGE = 1;
    private static final int MAX_RANGE = 20;
    private static final int MAX_SPEECH_LENGTH = 256;
    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    private static final int MIN_TIMEOUT_SECONDS = 5;
    private static final int MAX_TIMEOUT_SECONDS = 3600;
    private static final int MAX_PENDING_GREETINGS = 32;
    private static final Map<String, String> DEFAULT_MESSAGES = createDefaultMessages();

    private final DialogueRegistry registry;
    private final CitizenService citizens;
    private final DialogueSessions<UdpConnection, IsoPlayer> sessions;
    private final Map<DialogueSessions.Session<UdpConnection, IsoPlayer>, SessionState> states =
            new IdentityHashMap<>();
    private final Object lock = new Object();
    private final DefaultDialogueProvider builtinProvider = new DefaultDialogueProvider();
    private final Settings settings;
    private final ConfiguredDialogues configured;
    private final String speechPrefix;
    private final DialogueGreetingQueue<UdpConnection, IsoPlayer> pendingGreetings =
            new DialogueGreetingQueue<>(MAX_PENDING_GREETINGS);
    private long gameTick;
    private boolean closed;

    /**
     * Creates the dialogue service with default configuration values.
     *
     * @param registry shared dialogue registry used to resolve providers and NPC bindings
     * @param citizens active citizen service used for visibility and range validation
     * @throws NullPointerException if registry or citizens is null
     */
    public DialogueService(DialogueRegistry registry, CitizenService citizens) {
        this(registry, citizens, CommentedConfigurationNode.root());
    }

    /**
     * Creates the dialogue service from the dialogue configuration section.
     * <p>
     * Configured dialogue providers are installed before the built-in fallback provider. The
     * dialogue settings control range checks, inactivity timeouts and all private response texts.
     *
     * @param registry shared dialogue registry used to resolve providers and NPC bindings
     * @param citizens active citizen service used for visibility and range validation
     * @param root configuration root containing the {@code dialogue} section
     * @throws NullPointerException if registry, citizens, or root is null
     */
    public DialogueService(DialogueRegistry registry, CitizenService citizens, ConfigurationNode root) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.citizens = Objects.requireNonNull(citizens, "citizens");
        ConfigurationNode configRoot = Objects.requireNonNull(root, "root");
        this.settings = loadSettings(configRoot);
        this.speechPrefix = CitizenNames.prefix(configRoot);
        this.sessions = new DialogueSessions<>(System::currentTimeMillis, settings.timeoutMillis());
        this.configured = new ConfiguredDialogues(configRoot, registry);
        this.configured.install(BUILTIN_OWNER);
        registerBuiltin();
    }

    /**
     * Advances dialogue state by one game tick.
     * <p>
     * Expired sessions are ended, a bounded number of sessions are revalidated, and a bounded
     * number of queued participant actions are executed on the game thread.
     */
    public void tick() {
        List<DialogueContext> expiredContexts = new ArrayList<>();
        List<DialogueSessions.Session<UdpConnection, IsoPlayer>> due;
        List<DialogueSessions.Pending<UdpConnection, IsoPlayer>> actions;
        synchronized (lock) {
            if (closed) {
                return;
            }
            List<DialogueSessions.Session<UdpConnection, IsoPlayer>> expired = sessions.expire();
            for (DialogueSessions.Session<UdpConnection, IsoPlayer> session : expired) {
                SessionState state = states.remove(session);
                if (state != null) {
                    expiredContexts.add(state.context());
                }
            }
            due = sessions.claimValidationDue(MAX_VALIDATIONS_PER_TICK);
        }
        for (DialogueContext context : expiredContexts) {
            publishEnded(context);
        }
        for (DialogueSessions.Session<UdpConnection, IsoPlayer> session : due) {
            SessionState state = sessionState(session);
            if (state == null) {
                continue;
            }
            if (!validateSession(session, state)) {
                endSessionAndPublish(session);
            }
        }
        boolean hasPendingGreetings;
        synchronized (lock) {
            if (closed) {
                return;
            }
            actions = sessions.pollPending(MAX_PENDING_PER_TICK);
            hasPendingGreetings = !pendingGreetings.isEmpty();
            if (hasPendingGreetings) {
                gameTick++;
            }
        }
        for (DialogueSessions.Pending<UdpConnection, IsoPlayer> action : actions) {
            if (action.kind() == DialogueSessions.ActionKind.START) {
                startSessionInternal(action.key().connection(), action.key().player(),
                        action.npcId(), true);
            } else {
                processAction(action);
            }
        }
        if (hasPendingGreetings) {
            processPendingGreetings();
        }
    }

    /**
     * Returns the configured dialogue interaction range in tiles.
     *
     * @return configured interaction range in tiles between 1 and 20
     */
    public int range() {
        return settings.range();
    }

    /**
     * Shuts the dialogue service down, ends all sessions and publishes ended events once.
     */
    public void close() {
        List<DialogueContext> ended = new ArrayList<>();
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            List<DialogueSessions.Session<UdpConnection, IsoPlayer>> removed = sessions.removeAll();
            for (DialogueSessions.Session<UdpConnection, IsoPlayer> session : removed) {
                SessionState state = states.remove(session);
                if (state != null) {
                    ended.add(state.context());
                }
            }
            states.clear();
            pendingGreetings.clear();
        }
        for (DialogueContext context : ended) {
            publishEnded(context);
        }
    }

    /**
     * Ends all dialogues owned by a disconnected connection.
     *
     * @param connection disconnected client connection, ignored when null
     */
    public void disconnect(UdpConnection connection) {
        if (connection == null) {
            return;
        }
        List<DialogueContext> ended = new ArrayList<>();
        synchronized (lock) {
            List<DialogueSessions.Session<UdpConnection, IsoPlayer>> removed =
                    sessions.removeByConnection(connection);
            for (DialogueSessions.Session<UdpConnection, IsoPlayer> session : removed) {
                SessionState state = states.remove(session);
                if (state != null) {
                    ended.add(state.context());
                }
            }
            pendingGreetings.removeConnection(connection);
        }
        for (DialogueContext context : ended) {
            publishEnded(context);
        }
    }

    /**
     * Classifies one public local chat message synchronously.
     * <p>
     * Greetings, plain text answers and bare numbers retain normal local chat visibility while
     * dialogue actions are queued. Only explicit hash forms are private, including those addressed
     * to the current citizen by name. Providers are never invoked here.
     *
     * @param connection connection that sent the message
     * @param player actual player object that authored the message
     * @param text raw chat message text
     * @return true when the message must be consumed and not broadcast publicly
     */
    public boolean chat(UdpConnection connection, IsoPlayer player, String text) {
        if (connection == null || player == null || text == null) {
            return false;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return false;
        }
        DialogueText.Explicit explicit = DialogueText.parseExplicit(trimmed);
        if (explicit != null) {
            return handleExplicitChat(connection, player, trimmed, explicit);
        }
        synchronized (lock) {
            if (closed) {
                return false;
            }
            DialogueSessions.Session<UdpConnection, IsoPlayer> session =
                    sessions.active(connection, player);
            if (session != null) {
                if (!singlePlayerSlot(connection, player)) {
                    return false;
                }
                return classifyActiveChat(session, trimmed);
            }
        }
        return classifyPublicStart(connection, player, trimmed);
    }

    /**
     * Filters one radio chat message synchronously without triggering any dialogue action.
     * <p>
     * Explicit privacy-reserved hash forms are always suppressed. Text matching an active
     * session, including the current NPC name as a prefix, and text duplicating a brief recent
     * private reply are suppressed even after the session ended.
     *
     * @param connection connection that sent the radio message
     * @param text raw radio message text
     * @return true when the radio message must be suppressed
     */
    public boolean radio(UdpConnection connection, String text) {
        if (connection == null || text == null) {
            return false;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (DialogueText.parseExplicit(trimmed) != null) {
            return true;
        }
        synchronized (lock) {
            if (closed) {
                return false;
            }
            if (sessions.isRecentlyConsumed(connection, trimmed)) {
                return true;
            }
            List<DialogueSessions.Session<UdpConnection, IsoPlayer>> active =
                    sessions.activeForConnection(connection);
            for (DialogueSessions.Session<UdpConnection, IsoPlayer> session : active) {
                DialoguePage page = session.currentPage();
                SessionState state = states.get(session);
                String npcName = state == null ? null : state.context().npc().name();
                String suffix = DialogueText.suffixAfterName(trimmed, npcName);
                if (suffix != null && !suffix.isEmpty()
                        && DialogueText.parseExplicit(suffix) != null) {
                    return true;
                }
                if (!page.input().isEmpty() || page.options().isEmpty()) {
                    continue;
                }
                if (digitWithNpcName(trimmed, npcName) >= 0) {
                    return true;
                }
                if (matchWithNpcName(page, trimmed, npcName) != -1) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Handles the {@code /talk} command arguments and returns a private response string.
     * <p>
     * Supports starting a dialogue with a nearby visible citizen name, selecting a numbered or
     * phrase option, supplying free-form input on an input page, and cancelling the dialogue.
     * A visible citizen named by the complete command argument is started preferentially while
     * another dialogue is active; naming the active citizen redisplays its current page instead
     * of submitting the name as an answer. Accepted citizen names may use the configured network
     * name prefix or the bare logical name. Explicit hash forms keep their priority. Spoken page
     * text is delivered through overhead citizen speech while the returned string carries only
     * option lines or a terminal status, preventing duplicate system copies of the spoken text.
     *
     * @param connection connection that issued the command
     * @param player actual player object that issued the command
     * @param args raw command arguments after {@code /talk}, may be null
     * @return private response text, never null
     */
    public String command(UdpConnection connection, IsoPlayer player, String args) {
        if (connection == null || player == null) {
            return settings.message("playerOnly");
        }
        String trimmed = args == null ? "" : args.strip();
        expireSessionsNow();
        synchronized (lock) {
            if (closed) {
                return settings.message("unavailable");
            }
        }
        if (!singlePlayerSlot(connection, player)) {
            return settings.message("splitScreen");
        }
        if (!validOnlinePlayer(connection, player)) {
            return settings.message("unavailable");
        }
        cancelPendingGreetings(connection, player);
        DialogueSessions.Session<UdpConnection, IsoPlayer> session =
                activeSession(connection, player);
        if (trimmed.isEmpty()) {
            if (session == null) {
                return settings.message("usage");
            }
            SessionState state = sessionState(session);
            DialogueContext freshContext = state == null ? null : validatedContext(session, state);
            if (freshContext == null) {
                endSessionAndPublish(session);
                return settings.message("dialogueEnded");
            }
            DialoguePage page = session.currentPage();
            return deliverCommandPage(connection, freshContext.npc(), page, isTerminal(page));
        }
        if (trimmed.equalsIgnoreCase("cancel")) {
            if (session == null) {
                return settings.message("notTalking");
            }
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        if (session == null) {
            if (DialogueText.parseExplicit(trimmed) != null
                    || DialogueText.singleDigit(trimmed) >= 0) {
                return settings.message("notTalking");
            }
            List<String> candidates = DialogueText.addresseeCandidates(trimmed, speechPrefix);
            if (candidates.isEmpty()) {
                return settings.message("usage");
            }
            Citizen npc = findVisibleByCandidates(connection, player, candidates);
            if (npc == null) {
                String supplied = DialogueText.addressee(trimmed);
                return settings.format("noVisibleCitizen",
                        supplied == null ? trimmed : supplied);
            }
            return startCommandSession(connection, player, npc);
        }
        SessionState state = sessionState(session);
        if (state == null) {
            return settings.message("dialogueEnded");
        }
        DialogueCommandTarget.Selection exactTarget = null;
        if (DialogueText.singleDigit(trimmed) < 0) {
            exactTarget = DialogueCommandTarget.select(
                    trimmed, speechPrefix, state.context().npc(),
                    candidate -> findCitizenByName(candidate),
                    citizen -> citizenInRangeAndVisible(connection, player, citizen));
        }
        if (exactTarget != null && exactTarget.kind() == DialogueCommandTarget.Kind.OTHER) {
            return startCommandSession(connection, player, exactTarget.target());
        }
        DialogueContext freshContext = validatedContext(session, state);
        if (freshContext == null) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        DialoguePage page = session.currentPage();
        DialogueText.Explicit explicit = DialogueText.parseExplicit(trimmed);
        if (explicit != null) {
            return commandExplicit(session, page, explicit);
        }
        String npcName = freshContext.npc().name();
        String suffix = DialogueText.suffixAfterName(trimmed, npcName);
        if (suffix != null && !suffix.isEmpty()) {
            DialogueText.Explicit suffixExplicit = DialogueText.parseExplicit(suffix);
            if (suffixExplicit != null) {
                return commandExplicit(session, page, suffixExplicit);
            }
        }
        if (exactTarget != null) {
            if (exactTarget.kind() == DialogueCommandTarget.Kind.CURRENT) {
                return deliverCommandPage(connection, freshContext.npc(), page,
                        isTerminal(page));
            }
            if (exactTarget.kind() == DialogueCommandTarget.Kind.UNAVAILABLE) {
                return settings.format("noVisibleCitizen", exactTarget.name());
            }
        }
        int digit = digitWithNpcName(trimmed, npcName);
        if (digit == 0) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        if (!page.input().isEmpty()) {
            return respondSession(session, page.input(), trimmed);
        }
        if (page.options().isEmpty()) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        if (digit >= 1) {
            if (digit <= page.options().size()) {
                return selectSync(session, page, digit);
            }
            return settings.format("choiceRange", page.options().size());
        }
        return commandMatch(session, page, trimmed, npcName);
    }

    /**
     * Starts a private dialogue with the given citizen NPC on the next game tick.
     * <p>
     * The call validates the player connection, range, floor and visibility synchronously without
     * invoking the dialogue provider. Provider invocation and delivery happen in {@link #tick()}.
     *
     * @param connection connection of the requesting player
     * @param player actual player object requesting the dialogue
     * @param npc citizen NPC to talk to
     * @return true when start throttling allowed the request and the action was enqueued
     */
    public boolean startDialogue(UdpConnection connection, IsoPlayer player, Citizen npc) {
        if (connection == null || player == null || npc == null) {
            return false;
        }
        if (!singlePlayerSlot(connection, player) || !validOnlinePlayer(connection, player)) {
            return false;
        }
        cancelPendingGreetings(connection, player);
        Citizen latest = citizens.get(npc.id());
        if (latest == null || !citizenInRangeAndVisible(connection, player, latest)) {
            return false;
        }
        synchronized (lock) {
            if (closed) {
                return false;
            }
            if (!sessions.allowStart(connection, player)) {
                return false;
            }
            DialogueSessions.Pending<UdpConnection, IsoPlayer> queued = sessions.enqueue(
                    connection, player, npc.id(), null,
                    DialogueSessions.ActionKind.START, 0, "");
            return queued != null;
        }
    }

    /**
     * Silently starts a greeting dialogue with the given citizen when the player and citizen are
     * free.
     * <p>
     * Must be called on the game thread. The owning connection is resolved from the player and
     * the greeting request is always queued for two existing dialogue ticks instead of starting
     * synchronously, avoiding overhead speech that arrives before the client knows the speaker.
     * A successful return from this method only means the request was accepted into the queue and
     * does not guarantee delivery: the queued request is discarded when the original citizen
     * snapshot changed, when the player chose a dialogue action manually, or when the connection
     * disconnects. Refusals send no messages. Conditions and providers are evaluated and
     * revalidated outside dialogue locks before the start is committed.
     *
     * @param player online player who is being greeted
     * @param npc citizen NPC that greets the player
     * @return true when the greeting request was queued for deferred delivery, false when it was
     *         refused immediately
     */
    public boolean greet(IsoPlayer player, Citizen npc) {
        if (player == null || npc == null) {
            return false;
        }
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        if (connection == null) {
            return false;
        }
        return deferGreeting(connection, player, npc);
    }

    /**
     * Checks whether any participant currently has an active dialogue with the given citizen.
     * <p>
     * The lookup only examines sessions indexed by the NPC identifier and does not scan all
     * citizens or lock the NPC itself. Multiple participants may keep simultaneous sessions open.
     * If the citizen's confirmed health dropped below the dialogue baseline, its sessions are
     * ended first and published as ended so automation can react to danger or healing.
     *
     * @param citizenId identifier of the citizen, may be null
     * @return true when at least one non-expired session targets the citizen
     */
    public boolean talking(UUID citizenId) {
        if (citizenId == null) {
            return false;
        }
        synchronized (lock) {
            if (closed || !sessions.hasActiveSession(citizenId)) {
                return false;
            }
        }
        Citizen latest = citizens.get(citizenId);
        List<DialogueContext> ended = new ArrayList<>();
        boolean active;
        synchronized (lock) {
            if (closed) {
                return false;
            }
            for (DialogueSessions.Session<UdpConnection, IsoPlayer> session
                    : sessions.activeForNpc(citizenId)) {
                SessionState state = states.get(session);
                if (state == null) {
                    continue;
                }
                if (latest == null || state.damaged(latest)) {
                    if (sessions.end(session) != null) {
                        states.remove(session);
                        ended.add(state.context());
                    }
                }
            }
            active = sessions.hasActiveSession(citizenId);
        }
        for (DialogueContext context : ended) {
            publishEnded(context);
        }
        return active;
    }

    private boolean deferGreeting(UdpConnection connection, IsoPlayer player, Citizen npc) {
        if (connection == null || player == null || npc == null) {
            return false;
        }
        Citizen latest = citizens.get(npc.id());
        if (latest != npc || !citizenInRangeAndVisible(connection, player, latest)) {
            return false;
        }
        if (!greetingAvailable(connection, player, npc.id())) {
            return false;
        }
        synchronized (lock) {
            if (closed) {
                return false;
            }
            // The current tick advances the greeting counter before due requests are processed;
            // adding one keeps the actual deferral at two full game ticks after this request.
            long requestTick = gameTick + 1L;
            if (!pendingGreetings.schedule(connection, player, npc.id(), npc, requestTick)) {
                LOGGER.debug("Deferred greeting dropped because the pending queue is full for {} ({})",
                        npc.name(), npc.id());
                return false;
            }
            return true;
        }
    }

    private void processPendingGreetings() {
        List<DialogueGreetingQueue.Request<UdpConnection, IsoPlayer>> due;
        synchronized (lock) {
            if (closed || pendingGreetings.isEmpty()) {
                return;
            }
            due = pendingGreetings.due(gameTick);
        }
        for (DialogueGreetingQueue.Request<UdpConnection, IsoPlayer> pending : due) {
            UdpConnection connection = pending.connection();
            IsoPlayer player = pending.player();
            if (connection == null || player == null) {
                removePendingGreeting(pending);
                continue;
            }
            if (PlayerLookupUtils.getConnection(player).orElse(null) != connection) {
                removePendingGreeting(pending);
                continue;
            }
            Citizen latest = citizens.get(pending.npcId());
            if (!pending.matches(latest)
                    || !citizenInRangeAndVisible(connection, player, latest)
                    || !greetingAvailable(connection, player, pending.npcId())) {
                removePendingGreeting(pending);
                continue;
            }
            if (!removePendingGreeting(pending)) {
                continue;
            }
            startSessionInternal(connection, player, pending.npcId(), true, true, latest);
        }
    }

    private boolean removePendingGreeting(DialogueGreetingQueue.Request<UdpConnection, IsoPlayer> pending) {
        synchronized (lock) {
            return pendingGreetings.remove(pending);
        }
    }

    private void cancelPendingGreetings(UdpConnection connection, IsoPlayer player) {
        synchronized (lock) {
            if (!pendingGreetings.isEmpty()) {
                pendingGreetings.cancel(connection, player);
            }
        }
    }

    private void registerBuiltin() {
        if (registry.find(DEFAULT_DIALOGUE_ID).isPresent()) {
            return;
        }
        try {
            registry.register(BUILTIN_OWNER, DEFAULT_DIALOGUE_ID, builtinProvider);
        } catch (IllegalStateException e) {
            LOGGER.debug("Default dialogue provider was already registered", e);
        }
    }

    private boolean handleExplicitChat(UdpConnection connection, IsoPlayer player, String trimmed,
                                       DialogueText.Explicit explicit) {
        cancelPendingGreetings(connection, player);
        synchronized (lock) {
            if (closed) {
                return true;
            }
            DialogueSessions.Session<UdpConnection, IsoPlayer> session =
                    sessions.active(connection, player);
            if (session == null || !singlePlayerSlot(connection, player)) {
                return true;
            }
            sessions.recordConsumed(connection, trimmed);
            queueExplicit(sessions, session, session.currentPage(), explicit);
            return true;
        }
    }

    private boolean classifyActiveChat(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                       String trimmed) {
        cancelPendingGreetings(connection(session), player(session));
        SessionState state = states.get(session);
        String npcName = state == null ? null : state.context().npc().name();
        return routeLocalReply(sessions, session, trimmed, npcName);
    }

    /**
     * Queues an active reply and reports whether vanilla local chat must suppress it.
     *
     * @param sessions dialogue queue owned by the caller
     * @param session active dialogue for the sender
     * @param trimmed message after direct hash commands have been handled
     * @param npcName current addressee, if known
     * @param <C> connection identity type
     * @param <P> player identity type
     * @return true only for a private command following the citizen name
     */
    static <C, P> boolean routeLocalReply(DialogueSessions<C, P> sessions, DialogueSessions.Session<C, P> session,
                                          String trimmed, String npcName) {
        DialoguePage page = session.currentPage();
        String suffix = DialogueText.suffixAfterName(trimmed, npcName);
        if (suffix != null && !suffix.isEmpty()) {
            DialogueText.Explicit suffixExplicit = DialogueText.parseExplicit(suffix);
            if (suffixExplicit != null) {
                sessions.recordConsumed(connection(session), trimmed);
                queueExplicit(sessions, session, page, suffixExplicit);
                return true;
            }
        }
        if (!page.input().isEmpty()) {
            if (digitWithNpcName(trimmed, npcName) == 0) {
                sessions.recordConsumed(connection(session), trimmed);
                queueDigit(sessions, session, page, 0);
            }
            return false;
        }
        if (page.options().isEmpty()) {
            return false;
        }
        int digit = digitWithNpcName(trimmed, npcName);
        if (digit >= 0) {
            sessions.recordConsumed(connection(session), trimmed);
            queueDigit(sessions, session, page, digit);
            return false;
        }
        int result = matchWithNpcName(page, trimmed, npcName);
        if (result == -1) {
            return false;
        }
        sessions.recordConsumed(connection(session), trimmed);
        queueMatchResult(sessions, session, page, result);
        return false;
    }

    private boolean classifyPublicStart(UdpConnection connection, IsoPlayer player, String trimmed) {
        if (!singlePlayerSlot(connection, player) || !validOnlinePlayer(connection, player)) {
            return false;
        }
        synchronized (lock) {
            if (closed || sessions.active(connection, player) != null) {
                return false;
            }
        }
        String addressee = DialogueText.addressee(trimmed);
        if (addressee == null) {
            return false;
        }
        Citizen npc = findVisibleByName(connection, player, addressee);
        if (npc == null) {
            return false;
        }
        cancelPendingGreetings(connection, player);
        synchronized (lock) {
            if (closed || sessions.active(connection, player) != null
                    || !sessions.allowStart(connection, player)) {
                return false;
            }
            sessions.enqueue(connection, player, npc.id(), null,
                    DialogueSessions.ActionKind.START, 0, "");
        }
        return false;
    }

    private static <C, P> void queueExplicit(DialogueSessions<C, P> sessions,
                                            DialogueSessions.Session<C, P> session,
                                            DialoguePage page, DialogueText.Explicit explicit) {
        switch (explicit.kind()) {
            case CLOSE -> sessions.enqueue(connection(session), player(session), session.npcId(),
                    page, DialogueSessions.ActionKind.CLOSE, 0, "");
            case CHOICE -> {
                if (explicit.choice() >= 1 && explicit.choice() <= page.options().size()) {
                    sessions.enqueue(connection(session), player(session), session.npcId(), page,
                            DialogueSessions.ActionKind.CHOICE, explicit.choice(), "");
                }
            }
            case INPUT -> {
                String payload = explicit.payload();
                if (!page.input().isEmpty()) {
                    if (!payload.isEmpty()) {
                        sessions.enqueue(connection(session), player(session), session.npcId(), page,
                                DialogueSessions.ActionKind.INPUT, 0, payload);
                    }
                } else if (!page.options().isEmpty() && !payload.isEmpty()) {
                    queueMatchResult(sessions, session, page, DialogueAnswers.match(page, payload));
                }
            }
            case MALFORMED -> {
                // Consumed for privacy, but malformed forms never execute an action.
            }
            default -> {
                // Unknown explicit kinds are ignored after being consumed for privacy.
            }
        }
    }

    private static <C, P> void queueDigit(DialogueSessions<C, P> sessions, DialogueSessions.Session<C, P> session,
                                         DialoguePage page, int digit) {
        if (digit == 0) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.CLOSE, 0, "");
        } else if (digit >= 1 && digit <= page.options().size()) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.CHOICE, digit, "");
        }
    }

    private static <C, P> void queueMatchResult(DialogueSessions<C, P> sessions,
                                               DialogueSessions.Session<C, P> session,
                                               DialoguePage page, int result) {
        if (result == 0) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.CLOSE, 0, "");
        } else if (result == -2) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.AMBIGUOUS, 0, "");
        } else if (result >= 1 && result <= page.options().size()) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.CHOICE, result, "");
        }
    }

    private void processAction(DialogueSessions.Pending<UdpConnection, IsoPlayer> pending) {
        UdpConnection connection = pending.key().connection();
        IsoPlayer player = pending.key().player();
        DialogueSessions.Session<UdpConnection, IsoPlayer> session;
        SessionState state;
        synchronized (lock) {
            if (closed) {
                return;
            }
            session = sessions.find(connection, player);
            if (!sessions.matchesPending(session, pending) || !sessions.isActive(session)) {
                return;
            }
            state = states.get(session);
            if (state == null || !sessions.begin(session)) {
                return;
            }
        }
        try {
            DialogueSessions.ActionKind kind = pending.kind();
            if (kind == DialogueSessions.ActionKind.CLOSE) {
                endSessionAndPublish(session);
                sendPrivate(connection, settings.message("dialogueEnded"));
                return;
            }
            if (kind == DialogueSessions.ActionKind.AMBIGUOUS) {
                if (!validateSession(session, state)) {
                    endSessionAndPublish(session);
                    return;
                }
                synchronized (lock) {
                    sessions.touch(session, session.currentPage());
                }
                sendPrivate(connection, settings.message("ambiguous"));
                return;
            }
            DialoguePage page = pending.observedPage();
            if (page == null) {
                return;
            }
            if (kind == DialogueSessions.ActionKind.CHOICE) {
                int choice = pending.choice();
                if (choice < 1 || choice > page.options().size()) {
                    return;
                }
                String key = page.options().get(choice - 1).key();
                respondBegun(session, state, key, "", true);
            } else if (kind == DialogueSessions.ActionKind.INPUT) {
                if (page.input().isEmpty() || pending.input().isEmpty()) {
                    return;
                }
                respondBegun(session, state, page.input(), pending.input(), true);
            }
        } finally {
            synchronized (lock) {
                sessions.finish(session);
            }
        }
    }

    private String startCommandSession(UdpConnection connection, IsoPlayer player, Citizen npc) {
        return startSessionInternal(connection, player, npc.id(), true, false, null, true)
                .message();
    }

    private String startSessionInternal(UdpConnection connection, IsoPlayer player, UUID npcId,
                                        boolean deliver) {
        return startSessionInternal(connection, player, npcId, deliver, false, null, false)
                .message();
    }

    private StartOutcome startSessionInternal(UdpConnection connection, IsoPlayer player,
                                              UUID npcId, boolean deliver, boolean conditional,
                                              Citizen greetingNpc) {
        return startSessionInternal(connection, player, npcId, deliver, conditional, greetingNpc,
                false);
    }

    private StartOutcome startSessionInternal(UdpConnection connection, IsoPlayer player,
                                              UUID npcId, boolean deliver, boolean conditional,
                                              Citizen greetingNpc, boolean commandDelivery) {
        if (connection == null || player == null || npcId == null) {
            return new StartOutcome(false, settings.message("unavailable"));
        }
        if (!singlePlayerSlot(connection, player)) {
            return new StartOutcome(false,
                    settings.message(conditional ? "unavailable" : "splitScreen"));
        }
        if (!validOnlinePlayer(connection, player)) {
            return new StartOutcome(false, settings.message("unavailable"));
        }
        Citizen latest = citizens.get(npcId);
        if (latest == null || (conditional && latest != greetingNpc)
                || !citizenInRangeAndVisible(connection, player, latest)) {
            return new StartOutcome(false, settings.message("unavailable"));
        }
        if (conditional && !greetingAvailable(connection, player, npcId)) {
            return new StartOutcome(false, settings.message("unavailable"));
        }
        DialogueContext context = new DialogueContext(player, latest);
        ResolvedProvider resolved = resolveProvider(npcId, context, true);
        if (resolved == null) {
            return new StartOutcome(false, settings.message("unavailable"));
        }
        if (conditional) {
            if (!greetingAvailable(connection, player, npcId)) {
                return new StartOutcome(false, settings.message("unavailable"));
            }
            Citizen current = revalidateGreeting(connection, player, npcId, latest, resolved);
            if (current == null) {
                return new StartOutcome(false, settings.message("unavailable"));
            }
        }
        DialogueSessions.Session<UdpConnection, IsoPlayer> beforeProvider =
                sessionFor(connection, player);
        DialoguePage initial = callProvider(resolved.provider(), context, "", "");
        if (initial == null) {
            if (deliver && !conditional && !commandDelivery) {
                sendPrivate(connection, settings.message("unavailable"));
            }
            return new StartOutcome(false, settings.message("unavailable"));
        }
        if (!sessionUnchanged(connection, player, beforeProvider)) {
            return new StartOutcome(false, settings.message("unavailable"));
        }
        if (conditional) {
            Citizen current = revalidateGreeting(connection, player, npcId, latest, resolved);
            if (current == null) {
                return new StartOutcome(false, settings.message("unavailable"));
            }
            latest = current;
            context = new DialogueContext(player, latest);
        }
        DialogueSessions.Session<UdpConnection, IsoPlayer> session;
        SessionState oldState = null;
        synchronized (lock) {
            if (closed) {
                return new StartOutcome(false, settings.message("unavailable"));
            }
            if (conditional && !sessions.availableForGreeting(connection, player, npcId)) {
                return new StartOutcome(false, settings.message("unavailable"));
            }
            if (!conditional) {
                pendingGreetings.cancel(connection, player);
                DialogueSessions.Session<UdpConnection, IsoPlayer> old =
                        sessions.find(connection, player);
                if (old != null) {
                    sessions.end(old);
                    oldState = states.remove(old);
                }
            }
            session = sessions.start(connection, player, npcId, initial, conditional);
            states.put(session, new SessionState(context, resolved.provider(),
                    resolved.id()));
        }
        if (oldState != null) {
            publishEnded(oldState.context());
        }
        publishStarted(context);
        String formatted = settings.formatPage(initial);
        boolean terminal = isTerminal(initial);
        boolean active = sessionActive(session);
        if (deliver && active) {
            if (commandDelivery) {
                formatted = deliverCommandPage(connection, latest, initial, terminal);
            } else {
                deliverPage(connection, latest, initial);
            }
        }
        if (terminal) {
            endSessionAndPublish(session);
        }
        if (commandDelivery && deliver && !active) {
            formatted = settings.message(terminal ? "dialogueEnded" : "unavailable");
        }
        return new StartOutcome(true, formatted);
    }

    private DialogueSessions.Session<UdpConnection, IsoPlayer> sessionFor(
            UdpConnection connection, IsoPlayer player) {
        synchronized (lock) {
            return sessions.find(connection, player);
        }
    }

    private boolean sessionUnchanged(UdpConnection connection, IsoPlayer player,
                                     DialogueSessions.Session<UdpConnection, IsoPlayer> expected) {
        synchronized (lock) {
            return sessions.find(connection, player) == expected;
        }
    }

    private boolean greetingAvailable(UdpConnection connection, IsoPlayer player, UUID npcId) {
        synchronized (lock) {
            return !closed && sessions.availableForGreeting(connection, player, npcId);
        }
    }

    private Citizen revalidateGreeting(UdpConnection connection, IsoPlayer player, UUID npcId,
                                       Citizen expectedNpc, ResolvedProvider expected) {
        if (connection == null || player == null || npcId == null || expectedNpc == null) {
            return null;
        }
        if (PlayerLookupUtils.getConnection(player).orElse(null) != connection) {
            return null;
        }
        if (!singlePlayerSlot(connection, player) || !validOnlinePlayer(connection, player)) {
            return null;
        }
        Citizen latest = citizens.get(npcId);
        if (latest != expectedNpc || !citizenInRangeAndVisible(connection, player, latest)) {
            return null;
        }
        DialogueContext context = new DialogueContext(player, latest);
        ResolvedProvider resolved = resolveProvider(npcId, context, false);
        if (resolved == null || !resolved.id().equals(expected.id())
                || resolved.provider() != expected.provider()) {
            return null;
        }
        if (citizens.get(npcId) != expectedNpc) {
            return null;
        }
        return latest;
    }

    private String commandExplicit(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                   DialoguePage page, DialogueText.Explicit explicit) {
        switch (explicit.kind()) {
            case CLOSE -> {
                endSessionAndPublish(session);
                return settings.message("dialogueEnded");
            }
            case CHOICE -> {
                if (page.options().isEmpty()) {
                    return noMatchingOption(page);
                }
                if (explicit.choice() < 1 || explicit.choice() > page.options().size()) {
                    return settings.format("choiceRange", page.options().size());
                }
                return selectSync(session, page, explicit.choice());
            }
            case INPUT -> {
                if (!page.input().isEmpty()) {
                    if (explicit.payload().isEmpty()) {
                        return settings.message("enterReply");
                    }
                    return respondSession(session, page.input(), explicit.payload());
                }
                if (page.options().isEmpty() || explicit.payload().isEmpty()) {
                    return noMatchingOption(page);
                }
                int result = DialogueAnswers.match(page, explicit.payload());
                return commandMatchResult(session, page, result);
            }
            case MALFORMED -> {
                return noMatchingOption(page);
            }
            default -> {
                return settings.message("notTalking");
            }
        }
    }

    private String commandMatch(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                DialoguePage page, String text, String npcName) {
        int result = matchWithNpcName(page, text, npcName);
        return commandMatchResult(session, page, result);
    }

    private String commandMatchResult(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                      DialoguePage page, int result) {
        if (result == 0) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        if (result == -2) {
            return settings.message("ambiguous");
        }
        if (result >= 1 && result <= page.options().size()) {
            return selectSync(session, page, result);
        }
        return noMatchingOption(page);
    }

    private String noMatchingOption(DialoguePage page) {
        return settings.message("noMatchingOption") + "\n" + settings.formatPage(page);
    }

    private String selectSync(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                              DialoguePage page, int choice) {
        String key = page.options().get(choice - 1).key();
        return respondSession(session, key, "");
    }

    private String respondSession(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                  String key, String input) {
        synchronized (lock) {
            if (closed) {
                return settings.message("unavailable");
            }
            if (!sessions.isActive(session) || !sessions.begin(session)) {
                return settings.message("dialogueEnded");
            }
        }
        try {
            SessionState state = sessionState(session);
            if (state == null) {
                return settings.message("dialogueEnded");
            }
            return respondBegun(session, state, key, input, true, true);
        } finally {
            synchronized (lock) {
                sessions.finish(session);
            }
        }
    }

    private String respondBegun(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                SessionState state, String key, String input, boolean deliver) {
        return respondBegun(session, state, key, input, deliver, false);
    }

    private String respondBegun(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                SessionState state, String key, String input, boolean deliver,
                                boolean commandDelivery) {
        DialogueContext freshContext = validatedContext(session, state);
        if (freshContext == null) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        DialoguePage next = callProvider(state.provider(), freshContext, key, input);
        if (next == null) {
            endSessionAndPublish(session);
            if (deliver && !commandDelivery) {
                sendPrivate(session.key().connection(), settings.message("unavailable"));
            }
            return settings.message("unavailable");
        }
        boolean terminal = isTerminal(next);
        boolean committed;
        boolean ended = false;
        synchronized (lock) {
            if (closed || !sessions.contains(session)) {
                committed = false;
            } else {
                if (terminal) {
                    sessions.end(session);
                    states.remove(session);
                    ended = true;
                } else {
                    sessions.touch(session, next);
                }
                committed = true;
            }
        }
        if (!committed) {
            return settings.message("dialogueEnded");
        }
        String formatted = settings.formatPage(next);
        if (deliver) {
            if (commandDelivery) {
                formatted = deliverCommandPage(session.key().connection(), freshContext.npc(),
                        next, ended);
            } else {
                deliverPage(session.key().connection(), freshContext.npc(), next);
            }
        }
        if (ended) {
            publishEnded(state.context());
        }
        return formatted;
    }

    private void endSessionAndPublish(
            DialogueSessions.Session<UdpConnection, IsoPlayer> session) {
        SessionState state;
        synchronized (lock) {
            if (sessions.end(session) == null) {
                return;
            }
            state = states.remove(session);
        }
        if (state != null) {
            publishEnded(state.context());
        }
    }

    private void expireSessionsNow() {
        List<DialogueContext> ended = new ArrayList<>();
        synchronized (lock) {
            if (closed) {
                return;
            }
            List<DialogueSessions.Session<UdpConnection, IsoPlayer>> expired = sessions.expire();
            for (DialogueSessions.Session<UdpConnection, IsoPlayer> session : expired) {
                SessionState state = states.remove(session);
                if (state != null) {
                    ended.add(state.context());
                }
            }
        }
        for (DialogueContext context : ended) {
            publishEnded(context);
        }
    }

    private boolean validateSession(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                    SessionState state) {
        return validatedContext(session, state) != null;
    }

    private DialogueContext validatedContext(
            DialogueSessions.Session<UdpConnection, IsoPlayer> session, SessionState state) {
        UdpConnection connection = session.key().connection();
        IsoPlayer player = session.key().player();
        if (!singlePlayerSlot(connection, player) || !validOnlinePlayer(connection, player)) {
            return null;
        }
        Citizen latest = citizens.get(session.npcId());
        if (latest == null || !citizenInRangeAndVisible(connection, player, latest)
                || state.damaged(latest)) {
            return null;
        }
        DialogueContext context = new DialogueContext(player, latest);
        ResolvedProvider resolved = resolveProvider(session.npcId(), context, true);
        if (resolved == null || !resolved.id().equals(state.providerId())
                || resolved.provider() != state.provider()) {
            return null;
        }
        return context;
    }

    private boolean citizenInRangeAndVisible(UdpConnection connection, IsoPlayer player,
                                             Citizen citizen) {
        if (player.getSquare() == null) {
            return false;
        }
        int floor = (int) Math.floor(player.getZ());
        if (!DialogueSessions.withinRange(player.getX(), player.getY(), floor,
                citizen.x(), citizen.y(), citizen.z(), settings.range())) {
            return false;
        }
        return citizens.visible(citizen.id(), connection);
    }

    private static boolean validOnlinePlayer(UdpConnection connection, IsoPlayer player) {
        if (connection == null || player == null) {
            return false;
        }
        if (player.isDead() || !player.isAlive()) {
            return false;
        }
        if (!connection.isFullyConnected() || !connection.hasPlayer(player)) {
            return false;
        }
        short onlineId = player.getOnlineID();
        if (onlineId < 0 || GameServer.IDToPlayerMap.get(Short.valueOf(onlineId)) != player) {
            return false;
        }
        return !GameServer.isDelayedDisconnect(connection)
                && !GameServer.isDelayedDisconnect(player);
    }

    private static boolean singlePlayerSlot(UdpConnection connection, IsoPlayer player) {
        if (connection == null || player == null) {
            return false;
        }
        int count = 0;
        IsoPlayer only = null;
        for (int slot = 0; slot < PLAYER_SLOTS; slot++) {
            IsoPlayer current = connection.getPlayerAt(slot);
            if (current != null) {
                count++;
                only = current;
            }
        }
        return count == 1 && only == player;
    }

    private Citizen findCitizenByName(String name) {
        if (name == null) {
            return null;
        }
        try {
            return citizens.find(name);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to find citizen for dialogue: {}", name, e);
            return null;
        }
    }

    private Citizen findVisibleByName(UdpConnection connection, IsoPlayer player, String name) {
        if (connection == null || player == null || name == null) {
            return null;
        }
        Citizen citizen = findCitizenByName(name);
        if (citizen == null || !citizenInRangeAndVisible(connection, player, citizen)) {
            return null;
        }
        return citizen;
    }

    private Citizen findVisibleByCandidates(UdpConnection connection, IsoPlayer player,
                                            List<String> candidates) {
        for (String candidate : candidates) {
            Citizen citizen = findVisibleByName(connection, player, candidate);
            if (citizen != null) {
                return citizen;
            }
        }
        return null;
    }

    private ResolvedProvider resolveProvider(UUID npcId, DialogueContext context,
                                             boolean checkCondition) {
        String id = registry.bound(npcId)
                .orElseGet(() -> configured.providerId(context.npc(),
                        () -> personalityProviderId(context.npc())));
        DialogueProvider provider = registry.find(id).orElse(null);
        if (provider == null) {
            return null;
        }
        Predicate<DialogueContext> condition = registry.condition(id).orElse(null);
        if (checkCondition && condition != null) {
            try {
                if (!condition.test(context)) {
                    return null;
                }
            } catch (RuntimeException e) {
                LOGGER.error("Dialogue condition failed for {}", id, e);
                return null;
            }
        }
        return new ResolvedProvider(id, provider);
    }

    private String personalityProviderId(Citizen npc) {
        String id = citizens.personalityDialogue(npc.id());
        if (id == null || registry.find(id).isEmpty()) {
            return null;
        }
        return id;
    }

    private static DialoguePage callProvider(DialogueProvider provider, DialogueContext context,
                                             String key, String input) {
        try {
            DialoguePage page = provider.respond(context, key, input);
            if (page == null) {
                LOGGER.error("Dialogue provider returned a null page for citizen {} ({})",
                        context.npc().name(), context.npc().id());
            }
            return page;
        } catch (RuntimeException e) {
            LOGGER.error("Dialogue provider failed for citizen {} ({})",
                    context.npc().name(), context.npc().id(), e);
            return null;
        }
    }

    private DialogueSessions.Session<UdpConnection, IsoPlayer> activeSession(
            UdpConnection connection, IsoPlayer player) {
        synchronized (lock) {
            if (closed) {
                return null;
            }
            return sessions.active(connection, player);
        }
    }

    private SessionState sessionState(
            DialogueSessions.Session<UdpConnection, IsoPlayer> session) {
        synchronized (lock) {
            return states.get(session);
        }
    }

    private static <C, P> C connection(DialogueSessions.Session<C, P> session) {
        return session.key().connection();
    }

    private static <C, P> P player(DialogueSessions.Session<C, P> session) {
        return session.key().player();
    }

    private boolean speakCitizen(UdpConnection connection, Citizen npc, String text) {
        if (npc == null || text == null || text.isBlank()) {
            LOGGER.debug("Skipping overhead citizen speech because the speaker or text is unavailable");
            return false;
        }
        if (text.length() > MAX_SPEECH_LENGTH) {
            LOGGER.debug("Skipping overhead speech for citizen {} because text length {} exceeds {}",
                    npc.name(), text.length(), MAX_SPEECH_LENGTH);
            return false;
        }
        try {
            return CitizenSpeech.say(connection, npc, text, speechPrefix);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to deliver citizen speech from {}", npc.name(), e);
            return false;
        }
    }

    private void deliverPage(UdpConnection connection, Citizen npc, DialoguePage page) {
        deliverPage(connection, npc, page, true);
    }

    private boolean deliverPage(UdpConnection connection, Citizen npc, DialoguePage page,
                                boolean includeDetails) {
        if (connection == null || page == null) {
            return false;
        }
        if (speakCitizen(connection, npc, page.text())) {
            if (includeDetails) {
                String details = settings.formatDetails(page);
                if (!details.isBlank()) {
                    sendPrivate(connection, details);
                }
            }
            return true;
        }
        LOGGER.debug("Falling back to private server chat for citizen {} speech ({} characters)",
                npc == null ? "unknown" : npc.name(), page.text().length());
        if (!includeDetails && page.text().isBlank()) {
            return false;
        }
        String fallbackText = npc == null
                ? (includeDetails ? settings.formatPage(page) : page.text())
                : speechPrefix + npc.name() + ": "
                        + (includeDetails ? settings.formatPage(page) : page.text());
        sendPrivate(connection, fallbackText);
        return false;
    }

    private String deliverCommandPage(UdpConnection connection, Citizen npc, DialoguePage page,
                                      boolean terminal) {
        if (connection == null || page == null) {
            return terminal ? settings.message("dialogueEnded") : "";
        }
        deliverPage(connection, npc, page, false);
        String details = settings.formatDetails(page);
        if (!details.isBlank()) {
            return details;
        }
        return terminal ? settings.message("dialogueEnded") : "";
    }

    private boolean sessionActive(DialogueSessions.Session<UdpConnection, IsoPlayer> session) {
        synchronized (lock) {
            return !closed && sessions.isActive(session);
        }
    }

    private void sendPrivate(UdpConnection connection, String text) {
        if (connection == null || text == null || text.isBlank()) {
            return;
        }
        try {
            ChatServer.getInstance().sendMessageToServerChat(connection, text);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to send private dialogue message", e);
        }
    }

    private static boolean isTerminal(DialoguePage page) {
        return page.options().isEmpty() && page.input().isEmpty();
    }

    private static int matchWithNpcName(DialoguePage page, String text, String npcName) {
        String suffix = DialogueText.suffixAfterName(text, npcName);
        if (suffix != null && !suffix.isEmpty()) {
            int suffixResult = DialogueAnswers.match(page, suffix);
            if (suffixResult != -1) {
                return suffixResult;
            }
        }
        return DialogueAnswers.match(page, text);
    }

    private static int digitWithNpcName(String text, String npcName) {
        int digit = DialogueText.singleDigit(text);
        if (digit >= 0) {
            return digit;
        }
        String suffix = DialogueText.suffixAfterName(text, npcName);
        if (suffix == null || suffix.isEmpty()) {
            return -1;
        }
        return DialogueText.singleDigit(suffix);
    }

    private static void publishStarted(DialogueContext context) {
        try {
            EventManager.publish(CitizensEvents.DIALOGUE_STARTED, context);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to publish dialogue started event for citizen {} ({})",
                    context.npc().name(), context.npc().id(), e);
        }
    }

    private static void publishEnded(DialogueContext context) {
        try {
            EventManager.publish(CitizensEvents.DIALOGUE_ENDED, context);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to publish dialogue ended event for citizen {} ({})",
                    context.npc().name(), context.npc().id(), e);
        }
    }

    private static Map<String, String> createDefaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("playerOnly", "This command must be run by an in-game player.");
        messages.put("notTalking", "You are not in a dialogue.");
        messages.put("dialogueEnded", "Dialogue ended.");
        messages.put("unavailable", "Dialogue is unavailable right now.");
        messages.put("ambiguous", "That choice is ambiguous. Please choose a number.");
        messages.put("splitScreen", "Dialogue is unavailable for split-screen connections.");
        messages.put("usage", "Usage: /talk <citizen name> | <number> | <phrase> | <text> | cancel");
        messages.put("noVisibleCitizen", "No visible citizen named '{0}' nearby.");
        messages.put("choiceRange", "Choice must be between 1 and {0}.");
        messages.put("noMatchingOption", "No matching option.");
        messages.put("enterReply", "Please enter a reply.");
        messages.put("optionsHeader", "Reply options:");
        messages.put("optionFormat", DialogueText.DEFAULT_OPTION_FORMAT);
        messages.put("inputHint", DialogueText.DEFAULT_INPUT_HINT);
        return Collections.unmodifiableMap(messages);
    }

    static Settings loadSettings(ConfigurationNode root) {
        Objects.requireNonNull(root, "root");
        ConfigurationNode dialogue = root.node("dialogue");
        int range = readBoundedInt(dialogue.node("range"), DEFAULT_RANGE, MIN_RANGE, MAX_RANGE);
        int timeoutSeconds = readBoundedInt(dialogue.node("timeoutSeconds"),
                DEFAULT_TIMEOUT_SECONDS, MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS);
        ConfigurationNode messagesNode = dialogue.node("messages");
        Map<String, String> messages = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : DEFAULT_MESSAGES.entrySet()) {
            String key = entry.getKey();
            String defaultValue = entry.getValue();
            String value = messagesNode.node(key).getString(defaultValue);
            if (value == null || (value.isBlank() && !"inputHint".equals(key))) {
                value = defaultValue;
            }
            messages.put(key, value);
        }
        return new Settings(range, timeoutSeconds, messages);
    }

    private static int readBoundedInt(ConfigurationNode node, int fallback, int minimum,
                                      int maximum) {
        if (node == null) {
            return fallback;
        }
        Object raw = node.raw();
        if (raw instanceof Number number) {
            double numeric = number.doubleValue();
            if (Double.isFinite(numeric) && numeric == Math.floor(numeric)) {
                long value = number.longValue();
                if (value >= minimum && value <= maximum) {
                    return (int) value;
                }
            }
        }
        return fallback;
    }

    /**
     * Immutable parsed dialogue settings and message catalog.
     */
    static final class Settings {
        private final int range;
        private final int timeoutSeconds;
        private final Map<String, String> messages;

        private Settings(int range, int timeoutSeconds, Map<String, String> messages) {
            this.range = range;
            this.timeoutSeconds = timeoutSeconds;
            this.messages = Collections.unmodifiableMap(new LinkedHashMap<>(messages));
        }

        int range() {
            return range;
        }

        int timeoutSeconds() {
            return timeoutSeconds;
        }

        long timeoutMillis() {
            return timeoutSeconds * 1000L;
        }

        String message(String key) {
            String value = messages.get(key);
            if (value != null) {
                return value;
            }
            String fallback = DEFAULT_MESSAGES.get(key);
            return fallback == null ? "" : fallback;
        }

        String format(String key, Object... arguments) {
            return DialogueText.applyTemplate(message(key), arguments);
        }

        String formatPage(DialoguePage page) {
            return DialogueText.formatPage(page, formatDetails(page));
        }

        String formatDetails(DialoguePage page) {
            String details = DialogueText.formatDetails(page, message("optionFormat"), message("inputHint"));
            return page.options().isEmpty() ? details : message("optionsHeader") + "\n" + details;
        }
    }

    private static final class SessionState {
        private final DialogueContext context;
        private final DialogueProvider provider;
        private final String providerId;
        private final DialogueHealthGuard health;

        private SessionState(DialogueContext context, DialogueProvider provider,
                             String providerId) {
            this.context = context;
            this.provider = provider;
            this.providerId = providerId;
            this.health = new DialogueHealthGuard(context.npc().health());
        }

        private DialogueContext context() {
            return context;
        }

        private DialogueProvider provider() {
            return provider;
        }

        private String providerId() {
            return providerId;
        }

        private boolean damaged(Citizen latest) {
            return health.damaged(latest.health());
        }
    }

    private record ResolvedProvider(String id, DialogueProvider provider) {
    }

    private record StartOutcome(boolean accepted, String message) {
    }
}
