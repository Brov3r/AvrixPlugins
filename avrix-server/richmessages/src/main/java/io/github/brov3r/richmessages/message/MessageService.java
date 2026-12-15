package io.github.brov3r.richmessages.message;

import com.avrix.api.utils.ChatMessageUtils;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.types.HandWeapon;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Renders configured templates and sends them through the native server chat.
 */
public final class MessageService {
    private static final Logger LOGGER = LoggerFactory.getLogger(MessageService.class);
    private static final long DAMAGE_CONTEXT_TTL_MILLIS = 5000L;

    private final RichMessagesConfig config;
    private final VariantSelector variants;
    private final MessageContextFactory contextFactory;
    private final MessageDispatcher dispatcher;
    private final DamageTracker<IsoGameCharacter, IsoGameCharacter> recentDamage = new DamageTracker<>();
    private final DisconnectTracker<IsoPlayer> disconnects = new DisconnectTracker<>();
    private MessageTemplate pendingAdvertisement;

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
        this.config = MessageValidator.validate(config);
        this.variants = variants;
        this.contextFactory = new MessageContextFactory(this.config.general());
        this.dispatcher = new MessageDispatcher(this.config.general(), variants, broadcaster);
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

        Map<String, String> context = contextFactory.joinContext(player);
        dispatcher.sendBroadcast("join", config.join(), context, player);
        sendMotd(player, context);
    }

    private void sendMotd(IsoPlayer player, Map<String, String> context) {
        for (MessageTemplate template : motdMessages(player)) {
            dispatcher.sendPrivate(player, "motd", template, context);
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
     * Records a forced removal for the players carried by the closing connection.
     *
     * @param connection  connection being forcibly closed
     * @param description server-supplied reason for the forced removal
     */
    void recordDisconnect(UdpConnection connection, String description) {
        disconnects.record(connection.players, connection.usernames, description);
    }

    /**
     * Sends one leave, kick, or ban message for a disconnecting player.
     * <p>
     * A recorded forced removal selects the matching enabled moderation section; every other
     * disconnection, including disabled or missing moderation sections, uses the leave section.
     *
     * @param player disconnecting player
     */
    public void handleDisconnected(IsoPlayer player) {
        if (player == null) {
            return;
        }

        recentDamage.clear(player);
        Map<String, String> context = contextFactory.leaveContext(player);
        DisconnectTracker.Cause cause = disconnects.consume(player);
        DisconnectMessage message = disconnectMessage(cause);
        dispatcher.sendBroadcastExcept(message.key(), message.section(), context, player);
    }

    /**
     * Selects the announcement section for a disconnect cause.
     *
     * @param cause classified disconnect cause
     * @return enabled kick or ban section for a recorded forced removal, or the leave section otherwise
     */
    DisconnectMessage disconnectMessage(DisconnectTracker.Cause cause) {
        if (cause == DisconnectTracker.Cause.KICK && config.kick().enabled()) {
            return new DisconnectMessage("kick", config.kick());
        }
        if (cause == DisconnectTracker.Cause.BAN && config.ban().enabled()) {
            return new DisconnectMessage("ban", config.ban());
        }
        return new DisconnectMessage("leave", config.leave());
    }

    /**
     * Selected announcement key and section for one disconnected player.
     *
     * @param key     selection scope and diagnostic label
     * @param section configured message section to render
     */
    record DisconnectMessage(String key, MessageSection section) {
    }

    /**
     * Sends a death or PvP kill message for a dead player.
     * <p>
     * This entry point remains for direct callers that do not receive the attributed death event.
     * It delegates to {@link #handleDeath(IsoPlayer, IsoGameCharacter)} using the character's
     * current attacker, if any.
     *
     * @param character character that died
     */
    public void handleDeath(IsoGameCharacter character) {
        if (character instanceof IsoPlayer victim) {
            handleDeath(victim, victim.getAttackedBy());
        }
    }

    /**
     * Sends a death or PvP kill message for the committed death attribution.
     *
     * @param victim player character whose death was committed
     * @param killer character supplied by the kill operation, or {@code null}
     */
    void handleDeath(IsoPlayer victim, IsoGameCharacter killer) {
        if (victim == null) {
            return;
        }

        long now = System.currentTimeMillis();
        Optional<DamageTracker.Context<IsoGameCharacter>> recent =
                recentDamage.consume(victim, now, DAMAGE_CONTEXT_TTL_MILLIS);
        if (!shouldHandleDeath(config)) {
            return;
        }

        boolean recentFire = killer == null && recent
                .filter(context -> context.damageRecent(now, DAMAGE_CONTEXT_TTL_MILLIS))
                .map(context -> context.damageType())
                .filter(type -> DeathClassifier.FIRE.equalsIgnoreCase(type))
                .isPresent();
        boolean onFire = victim.isOnFire() || recentFire;
        String cause = DeathClassifier.classify(
                victim.isKilledByFall(),
                onFire,
                killer == victim,
                killer instanceof IsoPlayer,
                killer instanceof IsoZombie
        );
        boolean pvp = DeathClassifier.PVP.equals(cause);
        IsoGameCharacter contextKiller = pvp || DeathClassifier.ZOMBIE.equals(cause) ? killer : null;
        DamageTracker.Context<IsoGameCharacter> consumedHit = recent.orElse(null);
        DamageTracker.Context<IsoGameCharacter> matchingHit = pvp
                && consumedHit != null
                && consumedHit.attributedTo(contextKiller, now, DAMAGE_CONTEXT_TTL_MILLIS)
                ? consumedHit
                : null;
        Map<String, String> context = null;
        boolean killSent = false;

        if (pvp && config.kill().enabled()) {
            context = contextFactory.deathContext(victim, contextKiller, cause, matchingHit);
            IsoPlayer killerPlayer = contextKiller instanceof IsoPlayer player ? player : null;
            Map<String, String> killContext = contextFactory.copyForSubject(context, killerPlayer);
            killSent = dispatcher.sendBroadcast("kill", config.kill(), killContext, killerPlayer);
        }
        if (!config.death().enabled()) {
            return;
        }
        if (pvp && killSent && config.death().skipWhenKill()) {
            return;
        }
        if (context == null) {
            context = contextFactory.deathContext(victim, contextKiller, cause, matchingHit);
        }

        List<MessageTemplate> messages = MessageOverrideResolver.resolveDeath(
                config.death(),
                cause,
                PlayerIdentity.of(victim)
        );
        dispatcher.sendBroadcast("death." + cause, messages, context);
    }

    /**
     * Records a weapon hit and the weapon and distance observed at that moment.
     *
     * @param attacker character that landed the hit
     * @param victim   character that received the hit
     * @param weapon   weapon used for the hit, or {@code null} for an unarmed hit
     */
    void recordWeaponHit(IsoGameCharacter attacker, IsoGameCharacter victim, HandWeapon weapon) {
        if (!(victim instanceof IsoPlayer player)
                || !(attacker instanceof IsoPlayer attackerPlayer)
                || !shouldHandleDeath(config)) {
            return;
        }
        float distance = player.DistTo(attackerPlayer);
        recentDamage.recordWeaponHit(
                player,
                attackerPlayer,
                contextFactory.weaponDisplayName(weapon),
                distance,
                System.currentTimeMillis()
        );
    }

    /**
     * Records the latest damage type for a player.
     *
     * @param victim     character that received damage
     * @param damageType game damage type such as {@code FIRE} or {@code FALLDOWN}
     */
    void recordDamage(IsoGameCharacter victim, String damageType) {
        if (!(victim instanceof IsoPlayer player) || damageType == null || !shouldHandleDeath(config)) {
            return;
        }
        recentDamage.recordDamage(player, damageType, System.currentTimeMillis());
    }

    /**
     * Broadcasts one advertisement variant.
     */
    public void broadcastAdvertisement() {
        tryBroadcastAdvertisement(false);
    }

    /**
     * Broadcasts one advertisement variant and optionally retries the variant that previously failed.
     * <p>
     * A fresh attempt selects a variant and remembers it when every non-empty chunk fails. The
     * following retry reuses that pending variant exactly once, then forgets it. The current
     * player and server context is rendered again on every attempt.
     *
     * @param retry {@code true} to reuse the pending failed variant when one exists
     * @return {@code false} only when every non-empty chunk of a selected variant failed;
     *         {@code true} for partial, complete, empty, and disabled advertisements
     */
    boolean tryBroadcastAdvertisement(boolean retry) {
        return tryBroadcastAdvertisement(retry, contextFactory::advertisementContext);
    }

    /**
     * Broadcasts one advertisement variant using a lazily supplied rendering context.
     *
     * @param retry   {@code true} to reuse the pending failed variant when one exists
     * @param context supplier invoked only when a variant is actually rendered
     * @return {@code false} only when every non-empty chunk of a selected variant failed;
     *         {@code true} for partial, complete, empty, and disabled advertisements
     */
    boolean tryBroadcastAdvertisement(boolean retry, Supplier<Map<String, String>> context) {
        if (!config.advertisements().enabled()) {
            pendingAdvertisement = null;
            return true;
        }
        List<MessageTemplate> messages = config.advertisements().messages();
        if (messages.isEmpty()) {
            pendingAdvertisement = null;
            return true;
        }

        boolean retrying = retry && pendingAdvertisement != null;
        MessageTemplate template;
        if (retrying) {
            template = pendingAdvertisement;
            pendingAdvertisement = null;
        } else {
            pendingAdvertisement = null;
            template = config.advertisements().sequential()
                    ? variants.next("advertisements", messages)
                    : variants.pick("advertisements", messages);
        }
        if (template == null) {
            return true;
        }

        MessageDispatcher.Delivery delivery = dispatcher.sendAdvertisement(template, context.get());
        if (delivery == MessageDispatcher.Delivery.NONE) {
            if (!retrying) {
                pendingAdvertisement = template;
            }
            LOGGER.debug("Chat is not ready; advertisement was skipped");
            return false;
        }
        return true;
    }

    static boolean shouldHandleDeath(RichMessagesConfig config) {
        return config.death().enabled() || config.kill().enabled();
    }
}
