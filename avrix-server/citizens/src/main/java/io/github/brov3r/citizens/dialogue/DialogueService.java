package io.github.brov3r.citizens.dialogue;

import com.avrix.api.events.EventManager;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.api.DialogueContext;
import io.github.brov3r.citizens.api.DialoguePage;
import io.github.brov3r.citizens.api.DialogueProvider;
import io.github.brov3r.citizens.api.DialogueRegistry;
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
        synchronized (lock) {
            if (closed) {
                return;
            }
            actions = sessions.pollPending(MAX_PENDING_PER_TICK);
        }
        for (DialogueSessions.Pending<UdpConnection, IsoPlayer> action : actions) {
            if (action.kind() == DialogueSessions.ActionKind.START) {
                startSessionInternal(action.key().connection(), action.key().player(),
                        action.npcId(), true);
            } else {
                processAction(action);
            }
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
        }
        for (DialogueContext context : ended) {
            publishEnded(context);
        }
    }

    /**
     * Classifies one public local chat message synchronously.
     * <p>
     * Public greetings addressed to a visible nearby citizen pass through to public chat while a
     * private dialogue start is queued. Active dialogue answers, explicit hash forms and numeric
     * selections are consumed so they do not leak to public chat. Providers are never invoked here.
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
        DialogueSessions.Session<UdpConnection, IsoPlayer> session =
                activeSession(connection, player);
        if (trimmed.isEmpty()) {
            if (session == null) {
                return settings.message("usage");
            }
            SessionState state = sessionState(session);
            if (state == null || !validateSession(session, state)) {
                endSessionAndPublish(session);
                return settings.message("dialogueEnded");
            }
            return settings.formatPage(session.currentPage());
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
            String name = DialogueText.addressee(trimmed);
            if (name == null) {
                return settings.message("usage");
            }
            Citizen npc = findVisibleByName(connection, player, name);
            if (npc == null) {
                return settings.format("noVisibleCitizen", name);
            }
            return startSessionInternal(connection, player, npc.id(), false);
        }
        SessionState state = sessionState(session);
        if (state == null) {
            return settings.message("dialogueEnded");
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
        int digit = digitWithNpcName(trimmed, npcName);
        if (digit == 0) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        if (!page.input().isEmpty()) {
            return respondSession(session, page.input(), trimmed, false);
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
     * Checks whether any participant currently has an active dialogue with the given citizen.
     * <p>
     * The lookup only examines sessions indexed by the NPC identifier and does not scan all
     * citizens or lock the NPC itself. Multiple participants may keep simultaneous sessions open.
     *
     * @param citizenId identifier of the citizen, may be null
     * @return true when at least one non-expired session targets the citizen
     */
    public boolean talking(UUID citizenId) {
        if (citizenId == null) {
            return false;
        }
        synchronized (lock) {
            if (closed) {
                return false;
            }
            return sessions.hasActiveSession(citizenId);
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
            queueExplicit(session, session.currentPage(), explicit);
            return true;
        }
    }

    private boolean classifyActiveChat(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                       String trimmed) {
        DialoguePage page = session.currentPage();
        SessionState state = states.get(session);
        String npcName = state == null ? null : state.context().npc().name();
        String suffix = DialogueText.suffixAfterName(trimmed, npcName);
        if (suffix != null && !suffix.isEmpty()) {
            DialogueText.Explicit suffixExplicit = DialogueText.parseExplicit(suffix);
            if (suffixExplicit != null) {
                sessions.recordConsumed(connection(session), trimmed);
                queueExplicit(session, page, suffixExplicit);
                return true;
            }
        }
        if (!page.input().isEmpty()) {
            if (digitWithNpcName(trimmed, npcName) == 0) {
                sessions.recordConsumed(connection(session), trimmed);
                queueDigit(session, page, 0);
                return true;
            }
            return false;
        }
        if (page.options().isEmpty()) {
            return false;
        }
        int digit = digitWithNpcName(trimmed, npcName);
        if (digit >= 0) {
            sessions.recordConsumed(connection(session), trimmed);
            queueDigit(session, page, digit);
            return true;
        }
        int result = matchWithNpcName(page, trimmed, npcName);
        if (result == -1) {
            return false;
        }
        sessions.recordConsumed(connection(session), trimmed);
        queueMatchResult(session, page, result);
        return true;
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

    private void queueExplicit(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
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
                    queueMatchResult(session, page, DialogueAnswers.match(page, payload));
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

    private void queueDigit(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                            DialoguePage page, int digit) {
        if (digit == 0) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.CLOSE, 0, "");
        } else if (digit >= 1 && digit <= page.options().size()) {
            sessions.enqueue(connection(session), player(session), session.npcId(), page,
                    DialogueSessions.ActionKind.CHOICE, digit, "");
        }
    }

    private void queueMatchResult(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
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

    private String startSessionInternal(UdpConnection connection, IsoPlayer player, UUID npcId,
                                        boolean deliver) {
        if (connection == null || player == null || npcId == null) {
            return settings.message("unavailable");
        }
        if (!singlePlayerSlot(connection, player)) {
            return settings.message("splitScreen");
        }
        if (!validOnlinePlayer(connection, player)) {
            return settings.message("unavailable");
        }
        Citizen latest = citizens.get(npcId);
        if (latest == null || !citizenInRangeAndVisible(connection, player, latest)) {
            return settings.message("unavailable");
        }
        DialogueContext context = new DialogueContext(player, latest);
        ResolvedProvider resolved = resolveProvider(npcId, context, true);
        if (resolved == null) {
            return settings.message("unavailable");
        }
        DialoguePage initial = callProvider(resolved.provider(), context, "", "");
        if (initial == null) {
            if (deliver) {
                sendPrivate(connection, settings.message("unavailable"));
            }
            return settings.message("unavailable");
        }
        DialogueSessions.Session<UdpConnection, IsoPlayer> session;
        SessionState oldState = null;
        synchronized (lock) {
            if (closed) {
                return settings.message("unavailable");
            }
            DialogueSessions.Session<UdpConnection, IsoPlayer> old =
                    sessions.find(connection, player);
            if (old != null) {
                sessions.end(old);
                oldState = states.remove(old);
            }
            session = sessions.start(connection, player, npcId, initial);
            states.put(session, new SessionState(context, resolved.provider(),
                    resolved.id()));
        }
        if (oldState != null) {
            publishEnded(oldState.context());
        }
        publishStarted(context);
        String formatted = settings.formatPage(initial);
        if (deliver && sessionActive(session)) {
            deliverPage(connection, latest, initial);
        }
        if (isTerminal(initial)) {
            endSessionAndPublish(session);
        }
        return formatted;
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
                    return respondSession(session, page.input(), explicit.payload(), false);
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
        return respondSession(session, key, "", false);
    }

    private String respondSession(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                  String key, String input, boolean deliver) {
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
            return respondBegun(session, state, key, input, deliver);
        } finally {
            synchronized (lock) {
                sessions.finish(session);
            }
        }
    }

    private String respondBegun(DialogueSessions.Session<UdpConnection, IsoPlayer> session,
                                SessionState state, String key, String input, boolean deliver) {
        DialogueContext freshContext = validatedContext(session, state);
        if (freshContext == null) {
            endSessionAndPublish(session);
            return settings.message("dialogueEnded");
        }
        DialoguePage next = callProvider(state.provider(), freshContext, key, input);
        if (next == null) {
            endSessionAndPublish(session);
            if (deliver) {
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
            deliverPage(session.key().connection(), freshContext.npc(), next);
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
        if (latest == null || !citizenInRangeAndVisible(connection, player, latest)) {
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

    private Citizen findVisibleByName(UdpConnection connection, IsoPlayer player, String name) {
        if (connection == null || player == null || name == null) {
            return null;
        }
        Citizen citizen;
        try {
            citizen = citizens.find(name);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to find citizen for dialogue: {}", name, e);
            return null;
        }
        if (citizen == null || !citizenInRangeAndVisible(connection, player, citizen)) {
            return null;
        }
        return citizen;
    }

    private ResolvedProvider resolveProvider(UUID npcId, DialogueContext context,
                                             boolean checkCondition) {
        String id = registry.bound(npcId)
                .orElseGet(() -> configured.providerId(context.npc()));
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

    private static UdpConnection connection(
            DialogueSessions.Session<UdpConnection, IsoPlayer> session) {
        return session.key().connection();
    }

    private static IsoPlayer player(DialogueSessions.Session<UdpConnection, IsoPlayer> session) {
        return session.key().player();
    }

    private void deliverPage(UdpConnection connection, Citizen npc, DialoguePage page) {
        if (connection == null || page == null) {
            return;
        }
        boolean spoken = false;
        if (npc != null && page.text().length() <= MAX_SPEECH_LENGTH) {
            try {
                spoken = CitizenSpeech.say(connection, npc, page.text());
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to deliver citizen speech from {}", npc.name(), e);
                spoken = false;
            }
        }
        if (spoken) {
            String details = settings.formatDetails(page);
            if (!details.isBlank()) {
                sendPrivate(connection, details);
            }
        } else {
            sendPrivate(connection, settings.formatPage(page));
        }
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
            return DialogueText.formatPage(page, message("optionFormat"), message("inputHint"));
        }

        String formatDetails(DialoguePage page) {
            return DialogueText.formatDetails(page, message("optionFormat"), message("inputHint"));
        }
    }

    private record SessionState(DialogueContext context, DialogueProvider provider,
                                String providerId) {
    }

    private record ResolvedProvider(String id, DialogueProvider provider) {
    }
}
