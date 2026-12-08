package io.github.brov3r.richmessages.message;

import com.avrix.api.chat.ChatTextParser;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.GeneralSettings;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.TemplateRenderer;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.Role;
import zombie.inventory.types.HandWeapon;
import zombie.network.ServerOptions;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders configured templates and sends them through the native server chat.
 */
public final class MessageService {
    private static final Logger LOGGER = LoggerFactory.getLogger(MessageService.class);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String NATIVE_CHAT_COLOR = "0,128,255";
    private static final long DEATH_DEDUPLICATION_MILLIS = 3000L;

    private final RichMessagesConfig config;
    private final VariantSelector variants;
    private final Map<Short, Long> lastDeathAt = new HashMap<>();

    /**
     * Creates a message service for the supplied configuration.
     *
     * @param config   active configuration snapshot
     * @param variants variant selector shared by event messages and advertisements
     */
    public MessageService(RichMessagesConfig config, VariantSelector variants) {
        this.config = config;
        this.variants = variants;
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

        lastDeathAt.remove(player.getOnlineID());
        int onlineAfterLeave = Math.max(0, onlineCount() - 1);
        sendBroadcast("leave", config.leave(),
                baseContext(playerName(player), onlineAfterLeave, player), player);
    }

    /**
     * Sends a death or PvP kill message for a dead player.
     *
     * @param character character that died
     */
    public void handleDeath(IsoGameCharacter character) {
        if (!(character instanceof IsoPlayer victim)) {
            return;
        }
        if (isDuplicateDeath(victim)) {
            return;
        }

        IsoGameCharacter killer = victim.getAttackedBy();
        boolean pvp = killer instanceof IsoPlayer && killer != victim;
        String cause = cause(killer, victim);
        Map<String, String> context = deathContext(victim, killer, cause);
        boolean killSent = false;

        if (pvp && config.kill().enabled()) {
            Map<String, String> killContext = new HashMap<>(context);
            putSubject(killContext, killer instanceof IsoPlayer killerPlayer ? killerPlayer : null);
            killSent = sendBroadcast("kill", config.kill(), killContext, (IsoPlayer) killer);
        }
        if (!config.death().enabled()) {
            return;
        }
        if (pvp && killSent && config.death().skipWhenKill()) {
            return;
        }

        List<MessageTemplate> messages = MessageOverrideResolver.resolveDeath(
                config.death(),
                cause,
                PlayerIdentity.of(victim)
        );
        sendBroadcast("death." + cause, messages, context);
    }

    /**
     * Broadcasts one advertisement variant.
     */
    public void broadcastAdvertisement() {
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
        String rendered = render(template, context);
        if (!rendered.isBlank() && !ChatMessageUtils.broadcast(rendered)) {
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
        String rendered = render(template, context);
        if (rendered.isBlank()) {
            return false;
        }
        if (!ChatMessageUtils.broadcast(rendered)) {
            LOGGER.debug("Chat is not ready; message '{}' was skipped", key);
            return false;
        }
        return true;
    }

    private void sendPrivate(IsoPlayer player, String key, MessageTemplate template, Map<String, String> context) {
        if (player == null || template == null) {
            return;
        }
        String rendered = render(template, context);
        if (rendered.isBlank()) {
            return;
        }
        if (!ChatMessageUtils.sendMessage(player, rendered)) {
            LOGGER.debug("Chat is not ready; private message '{}' was skipped", key);
        }
    }

    private String render(MessageTemplate template, Map<String, String> context) {
        if (template == null) {
            return "";
        }

        String rendered = TemplateRenderer.render(template.text(), context);
        if (rendered.isBlank()) {
            return rendered;
        }

        String color = template.color();
        if (color == null || color.isBlank()) {
            color = config.general().defaultColor();
        }
        if (color == null || color.isBlank()) {
            color = NATIVE_CHAT_COLOR;
        }
        return ChatTextParser.parse(rendered, config.general().colorsEnabled(), color);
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
        PlayerPlaceholders.put(
                context,
                prefix,
                role == null ? null : role.getName(),
                player.getPing(),
                player.getSteamID()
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

    private String cause(IsoGameCharacter killer, IsoPlayer victim) {
        if (killer instanceof IsoPlayer) {
            return "pvp";
        }
        if (killer instanceof IsoZombie) {
            return "zombie";
        }
        if (victim.isOnFire()) {
            return "fire";
        }
        return "environment";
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
        try {
            return String.format(Locale.ROOT, config.general().distanceFormat(), tiles);
        } catch (IllegalArgumentException exception) {
            return String.format(Locale.ROOT, "%.1f", tiles);
        }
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
}
