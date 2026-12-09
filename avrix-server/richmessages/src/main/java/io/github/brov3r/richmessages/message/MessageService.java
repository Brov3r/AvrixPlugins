package io.github.brov3r.richmessages.message;

import com.avrix.api.chat.ChatTextParser;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.GeneralSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.TemplateRenderer;
import io.github.brov3r.richmessages.text.TextChunker;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.Role;
import zombie.inventory.types.HandWeapon;
import zombie.network.ServerOptions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Renders configured templates and sends them through the native server chat.
 */
public final class MessageService {
    private static final Logger LOGGER = LoggerFactory.getLogger(MessageService.class);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String NATIVE_CHAT_COLOR = "0,128,255";
    private static final String FALLBACK_DISTANCE_FORMAT = "%.1f";
    private static final String FIRE_DAMAGE_TYPE = "FIRE";
    private static final Pattern DISTANCE_CONVERSION = Pattern.compile("%(?:[-+0,#]*\\d*(?:\\.\\d+)?)[fFeEgG]");
    private static final long DEATH_DEDUPLICATION_MILLIS = 3000L;
    private static final long DAMAGE_CONTEXT_TTL_MILLIS = 5000L;

    private final RichMessagesConfig config;
    private final VariantSelector variants;
    private final Predicate<String> broadcaster;
    private final String distanceFormat;
    private final Map<Short, Long> lastDeathAt = new HashMap<>();
    private final DamageTracker<IsoGameCharacter> recentDamage = new DamageTracker<>();

    /**
     * Creates a message service for the supplied configuration.
     *
     * @param config   active configuration snapshot
     * @param variants variant selector shared by event messages and advertisements
     */
    public MessageService(RichMessagesConfig config, VariantSelector variants) {
        this(config, variants, ChatMessageUtils::broadcast);
    }

    MessageService(RichMessagesConfig config, VariantSelector variants, Predicate<String> broadcaster) {
        this.config = config;
        this.variants = variants;
        this.broadcaster = broadcaster;
        this.distanceFormat = normalizeDistanceFormat(config.general().distanceFormat());
        validateTemplates();
    }

    /**
     * Sends join and MOTD messages for a newly connected player.
     *
     * @param player connected player
     */
    public void handleConnected(IsoPlayer player) {
        if (player == null) {
            return;
        }

        Map<String, String> context = baseContext(playerName(player), onlineCount(), player);
        sendBroadcast("join", config.join(), context, player);
        sendMotd(player, context);
    }

    private void sendMotd(IsoPlayer player, Map<String, String> context) {
        for (MessageTemplate template : motdMessages(player)) {
            sendPrivate(player, "motd", template, context);
        }
    }

    /**
     * Selects the MOTD messages for one join.
     *
     * @return every configured message in order, or one random variant
     */
    List<MessageTemplate> motdMessages() {
        return motdMessages((PlayerIdentity) null);
    }

    /**
     * Selects the MOTD messages for one joining player, applying role and player overrides.
     *
     * @param player joining player, or {@code null} to use default variants
     * @return every configured message in order, or one random variant
     */
    List<MessageTemplate> motdMessages(IsoPlayer player) {
        return motdMessages(PlayerIdentity.of(player));
    }

    /**
     * Selects the MOTD messages for one player identity.
     *
     * @param identity player identity, or {@code null} to use default variants
     * @return every configured message in order, or one random variant
     */
    List<MessageTemplate> motdMessages(PlayerIdentity identity) {
        if (!config.motd().enabled()) {
            return List.of();
        }
        List<MessageTemplate> messages = MessageOverrideResolver.resolve(
                config.motd().overrides(),
                config.motd().messages(),
                identity
        );
        if (config.motd().sendAll()) {
            return messages;
        }
        MessageTemplate template = variants.pick("motd", messages);
        return template == null ? List.of() : List.of(template);
    }

    /**
     * Sends a leave message for a disconnecting player.
     *
     * @param player disconnecting player
     */
    public void handleDisconnected(IsoPlayer player) {
        if (player == null) {
            return;
        }

        short onlineId = player.getOnlineID();
        lastDeathAt.remove(onlineId);
        recentDamage.clear(onlineId);
        int onlineAfterLeave = Math.max(0, onlineCount() - 1);
        sendBroadcastExcept("leave", config.leave(),
                baseContext(playerName(player), onlineAfterLeave, player), player);
    }

    /**
     * Sends a death or PvP kill message for a dead player.
     *
     * @param character character that died
     */
    public void handleDeath(IsoGameCharacter character) {
        if (!(character instanceof IsoPlayer victim) || !shouldHandleDeath(config)) {
            return;
        }
        if (isDuplicateDeath(victim)) {
            return;
        }

        long now = System.currentTimeMillis();
        short onlineId = victim.getOnlineID();
        IsoGameCharacter killer = recentDamage.attacker(onlineId, now, DAMAGE_CONTEXT_TTL_MILLIS).orElse(null);
        String damageType = recentDamage.lastDamageType(onlineId, now, DAMAGE_CONTEXT_TTL_MILLIS).orElse("");

        boolean selfKill = killer == victim;
        boolean onFire = victim.isOnFire() || FIRE_DAMAGE_TYPE.equalsIgnoreCase(damageType);
        boolean killedByFall = victim.isKilledByFall();
        String cause = DeathClassifier.classify(
                killedByFall,
                onFire,
                selfKill,
                killer instanceof IsoPlayer,
                killer instanceof IsoZombie
        );
        IsoGameCharacter contextKiller = selfKill ? null : killer;
        boolean pvp = DeathClassifier.PVP.equals(cause);
        Map<String, String> context = null;
        boolean killSent = false;

        if (pvp && config.kill().enabled()) {
            context = deathContext(victim, contextKiller, cause);
            Map<String, String> killContext = new HashMap<>(context);
            IsoPlayer killerPlayer = contextKiller instanceof IsoPlayer player ? player : null;
            putSubject(killContext, killerPlayer);
            killSent = sendBroadcast("kill", config.kill(), killContext, killerPlayer);
        }
        if (!config.death().enabled()) {
            return;
        }
        if (pvp && killSent && config.death().skipWhenKill()) {
            return;
        }
        if (context == null) {
            context = deathContext(victim, contextKiller, cause);
        }

        List<MessageTemplate> messages = MessageOverrideResolver.resolveDeath(
                config.death(),
                cause,
                PlayerIdentity.of(victim)
        );
        sendBroadcast("death." + cause, messages, context);
    }

    /**
     * Records a weapon hit so a later death can be attributed to a recent attacker.
     *
     * @param attacker character that landed the hit
     * @param victim   character that received the hit
     */
    void recordWeaponHit(IsoGameCharacter attacker, IsoGameCharacter victim) {
        if (victim instanceof IsoPlayer player) {
            recentDamage.recordWeaponHit(player.getOnlineID(), attacker, System.currentTimeMillis());
        }
    }

    /**
     * Records the latest damage type for a player.
     *
     * @param victim     character that received damage
     * @param damageType game damage type such as {@code FIRE} or {@code FALLDOWN}
     */
    void recordDamage(IsoGameCharacter victim, String damageType) {
        if (victim instanceof IsoPlayer player && damageType != null) {
            recentDamage.recordDamage(player.getOnlineID(), damageType, System.currentTimeMillis());
        }
    }

    /**
     * Broadcasts one advertisement variant.
     */
    public void broadcastAdvertisement() {
        if (!config.advertisements().enabled()) {
            return;
        }
        List<MessageTemplate> messages = config.advertisements().messages();
        if (messages.isEmpty()) {
            return;
        }

        MessageTemplate template = config.advertisements().sequential()
                ? variants.next("advertisements", messages)
                : variants.pick("advertisements", messages);
        if (template == null) {
            return;
        }

        Map<String, String> context = baseContext("", onlineCount(), null);
        List<String> chunks = render(template, context);
        boolean sent = false;
        for (String chunk : chunks) {
            if (broadcaster.test(chunk)) {
                sent = true;
            } else {
                LOGGER.debug("Chat is not ready; advertisement chunk was skipped");
            }
        }
        if (!sent && !chunks.isEmpty()) {
            LOGGER.debug("Chat is not ready; advertisement was skipped");
        }
    }

    private boolean sendBroadcast(
            String key,
            MessageSection section,
            Map<String, String> context,
            IsoPlayer subject
    ) {
        if (section == null || !section.enabled()) {
            return false;
        }
        List<MessageTemplate> messages = MessageOverrideResolver.resolve(
                section.overrides(),
                section.messages(),
                PlayerIdentity.of(subject)
        );
        return sendBroadcast(key, messages, context);
    }

    private boolean sendBroadcast(String key, List<MessageTemplate> messages, Map<String, String> context) {
        MessageTemplate template = variants.pick(key, messages);
        List<String> chunks = render(template, context);
        if (chunks.isEmpty()) {
            return false;
        }

        boolean sent = false;
        for (String chunk : chunks) {
            if (broadcaster.test(chunk)) {
                sent = true;
            } else {
                LOGGER.debug("Chat is not ready; message '{}' chunk was skipped", key);
            }
        }
        return sent;
    }

    private boolean sendBroadcastExcept(
            String key,
            MessageSection section,
            Map<String, String> context,
            IsoPlayer excluded
    ) {
        if (section == null || !section.enabled()) {
            return false;
        }
        List<MessageTemplate> messages = MessageOverrideResolver.resolve(
                section.overrides(),
                section.messages(),
                PlayerIdentity.of(excluded)
        );
        MessageTemplate template = variants.pick(key, messages);
        List<String> chunks = render(template, context);
        if (chunks.isEmpty()) {
            return false;
        }

        List<IsoPlayer> recipients = recipientsExcept(PlayerLookupUtils.getOnlinePlayers(), excluded);
        if (recipients.isEmpty()) {
            return false;
        }
        boolean sent = false;
        for (String chunk : chunks) {
            for (IsoPlayer recipient : recipients) {
                if (ChatMessageUtils.sendMessage(recipient, chunk)) {
                    sent = true;
                }
            }
        }
        return sent;
    }

    private void sendPrivate(IsoPlayer player, String key, MessageTemplate template, Map<String, String> context) {
        if (player == null || template == null) {
            return;
        }
        List<String> chunks = render(template, context);
        for (String chunk : chunks) {
            if (!ChatMessageUtils.sendMessage(player, chunk)) {
                LOGGER.debug("Chat is not ready; private message '{}' chunk was skipped", key);
            }
        }
    }

    private List<String> render(MessageTemplate template, Map<String, String> context) {
        if (template == null) {
            return List.of();
        }

        String rendered = TemplateRenderer.render(template.text(), context);
        if (rendered.isBlank()) {
            return List.of();
        }

        String color = template.color();
        if (color == null || color.isBlank()) {
            color = config.general().defaultColor();
        }
        if (color == null || color.isBlank()) {
            color = NATIVE_CHAT_COLOR;
        }
        String parsed = ChatTextParser.parse(rendered, config.general().colorsEnabled(), color);
        return TextChunker.split(parsed, TextChunker.MAX_MESSAGE_BYTES);
    }

    private Map<String, String> baseContext(String playerName, int online, IsoPlayer subject) {
        Map<String, String> context = new HashMap<>();
        context.put("PLAYER", playerName);
        context.put("SERVERNAME", serverName());
        context.put("ONLINE", Integer.toString(online));
        context.put("MAXPLAYERS", Integer.toString(ServerOptions.getInstance().getMaxPlayers()));
        context.put("DATE", LocalDate.now().format(DATE_FORMAT));
        context.put("TIME", LocalTime.now().format(TIME_FORMAT));
        putSubject(context, subject);
        return context;
    }

    private void putSubject(Map<String, String> context, IsoPlayer player) {
        putPlayerDetails(context, "", player);
    }

    private void putPlayerDetails(Map<String, String> context, String prefix, IsoPlayer player) {
        if (player == null) {
            PlayerPlaceholders.putUnknown(context, prefix);
            return;
        }

        Role role = player.getRole();
        OptionalInt lastPing = PlayerLookupUtils.getConnection(player)
                .map(connection -> OptionalInt.of(connection.getLastPing()))
                .orElseGet(OptionalInt::empty);
        PlayerPlaceholders.put(
                context,
                prefix,
                role == null ? null : role.getName(),
                PlayerPlaceholders.connectionPing(lastPing),
                PlayerPlaceholders.steamId(PlayerLookupUtils.getSteamId(player))
        );
    }

    private String serverName() {
        String name = ServerOptions.getInstance().getOption("PublicName");
        return name == null || name.isBlank() ? "Server" : name;
    }

    private Map<String, String> deathContext(IsoPlayer victim, IsoGameCharacter killer, String cause) {
        Map<String, String> context = baseContext(playerName(victim), onlineCount(), victim);
        context.put("VICTIM", playerName(victim));
        context.put("ATTACKER", attackerName(killer));
        context.put("KILLER", attackerName(killer));
        context.put("WEAPON", weaponName(killer));
        context.put("DISTANCE", distance(victim, killer));
        context.put("CAUSE", cause);
        putPlayerDetails(context, "VICTIM", victim);
        putPlayerDetails(context, "ATTACKER", killer instanceof IsoPlayer attacker ? attacker : null);
        return context;
    }

    private String attackerName(IsoGameCharacter killer) {
        GeneralSettings general = config.general();
        if (killer instanceof IsoPlayer player) {
            return playerName(player);
        }
        if (killer instanceof IsoZombie) {
            return general.zombieAttacker();
        }
        if (killer == null) {
            return general.environmentAttacker();
        }
        return general.unknownAttacker();
    }

    private String weaponName(IsoGameCharacter killer) {
        if (!(killer instanceof IsoPlayer player)) {
            return "";
        }

        HandWeapon weapon = player.getUseHandWeapon();
        if (weapon == null && player.getPrimaryHandItem() instanceof HandWeapon primary) {
            weapon = primary;
        }
        if (weapon == null) {
            return config.general().bareHands();
        }

        String displayName = weapon.getDisplayName();
        if (displayName == null || displayName.isBlank()) {
            displayName = weapon.getFullType();
        }
        return displayName == null || displayName.isBlank() ? config.general().bareHands() : displayName;
    }

    private String distance(IsoPlayer victim, IsoGameCharacter killer) {
        if (killer == null) {
            return "";
        }
        float tiles = victim.DistTo(killer);
        return String.format(Locale.ROOT, distanceFormat, tiles);
    }

    private String playerName(IsoPlayer player) {
        String displayName = player.getDisplayName();
        if (displayName != null && !displayName.isBlank()) {
            return displayName;
        }
        String username = player.getUsername();
        return username == null ? "" : username;
    }

    private int onlineCount() {
        return PlayerLookupUtils.getOnlinePlayerCount();
    }

    private boolean isDuplicateDeath(IsoPlayer victim) {
        long now = System.currentTimeMillis();
        Long previous = lastDeathAt.put(victim.getOnlineID(), now);
        return previous != null && now - previous < DEATH_DEDUPLICATION_MILLIS;
    }

    private void validateTemplates() {
        MotdSettings motd = config.motd();
        validateSection(config.join());
        validateSection(config.leave());
        validateSection(config.kill());
        validateTemplates(motd.messages());
        validateOverrides(motd.overrides());
        validateDeathTemplates(config.death());
        validateTemplates(config.advertisements().messages());
    }

    private void validateSection(MessageSection section) {
        validateTemplates(section.messages());
        validateOverrides(section.overrides());
    }

    private void validateOverrides(List<MessageOverride> overrides) {
        for (MessageOverride override : overrides) {
            validateTemplates(override.messages());
        }
    }

    private void validateDeathTemplates(DeathSettings death) {
        validateTemplates(death.pvp());
        validateTemplates(death.zombie());
        validateTemplates(death.environment());
        validateTemplates(death.fallback());
        for (DeathOverride override : death.overrides()) {
            validateTemplates(override.pvp());
            validateTemplates(override.zombie());
            validateTemplates(override.environment());
            validateTemplates(override.fallback());
        }
    }

    private void validateTemplates(List<MessageTemplate> templates) {
        for (MessageTemplate template : templates) {
            int bytes = template.text().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > TextChunker.MAX_MESSAGE_BYTES) {
                LOGGER.warn("Message template is {} bytes and will be split into multiple chat lines", bytes);
            }
        }
    }

    static boolean shouldHandleDeath(RichMessagesConfig config) {
        return config.death().enabled() || config.kill().enabled();
    }

    static String normalizeDistanceFormat(String format) {
        if (format == null || format.isBlank()) {
            return FALLBACK_DISTANCE_FORMAT;
        }
        if (!DISTANCE_CONVERSION.matcher(format).find()) {
            LOGGER.warn("Invalid distanceFormat '{}': expected one floating-point conversion; using {}",
                    format, FALLBACK_DISTANCE_FORMAT);
            return FALLBACK_DISTANCE_FORMAT;
        }
        try {
            String formatted = String.format(Locale.ROOT, format, 1.0f);
            if (formatted.indexOf('\n') >= 0 || formatted.indexOf('\r') >= 0) {
                LOGGER.warn("Invalid distanceFormat '{}': line breaks are not allowed; using {}",
                        format, FALLBACK_DISTANCE_FORMAT);
                return FALLBACK_DISTANCE_FORMAT;
            }
            return format;
        } catch (IllegalFormatException exception) {
            LOGGER.warn("Invalid distanceFormat '{}'; using {}", format, FALLBACK_DISTANCE_FORMAT, exception);
            return FALLBACK_DISTANCE_FORMAT;
        }
    }

    static <T> List<T> recipientsExcept(List<T> recipients, T excluded) {
        if (recipients == null || recipients.isEmpty()) {
            return List.of();
        }
        List<T> filtered = new ArrayList<>(recipients.size());
        for (T recipient : recipients) {
            if (recipient != excluded) {
                filtered.add(recipient);
            }
        }
        return filtered;
    }
}
