package io.github.brov3r.richmessages.message;

import com.avrix.api.chat.ChatTextParser;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.GeneralSettings;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.text.TemplateRenderer;
import io.github.brov3r.richmessages.text.TextChunker;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Renders templates and delivers chat messages through the native server chat.
 */
final class MessageDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger(MessageDispatcher.class);
    private static final String NATIVE_CHAT_COLOR = "0,128,255";

    private final GeneralSettings general;
    private final VariantSelector variants;
    private final Predicate<String> broadcaster;

    /**
     * Creates a dispatcher for the supplied settings and transport.
     *
     * @param general     general settings used for colors and default values
     * @param variants    variant selector used to pick a message variant
     * @param broadcaster transport used to submit a rendered server chat message
     */
    MessageDispatcher(GeneralSettings general, VariantSelector variants, Predicate<String> broadcaster) {
        this.general = general;
        this.variants = variants;
        this.broadcaster = broadcaster;
    }

    /**
     * Resolves section variants and sends one variant to every player.
     *
     * @param key     selection scope and diagnostic label
     * @param section configured message section
     * @param context rendering context
     * @param subject player used to resolve role and player overrides
     * @return {@code true} only when every non-empty chunk was delivered
     */
    boolean sendBroadcast(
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

    /**
     * Sends one selected variant from the supplied list to every player.
     *
     * @param key      selection scope and diagnostic label
     * @param messages available variants
     * @param context  rendering context
     * @return {@code true} only when every non-empty chunk was delivered
     */
    boolean sendBroadcast(String key, List<MessageTemplate> messages, Map<String, String> context) {
        MessageTemplate template = variants.pick(key, messages);
        List<String> chunks = render(template, context);
        if (chunks.isEmpty()) {
            return false;
        }

        Delivery delivery = deliver(chunks, broadcaster);
        if (delivery != Delivery.COMPLETE) {
            LOGGER.debug("Chat is not ready; message '{}' chunk was skipped", key);
        }
        return delivery == Delivery.COMPLETE;
    }

    /**
     * Sends section variants to every online connection except the departing player's connection.
     *
     * @param key      selection scope and diagnostic label
     * @param section  configured message section
     * @param context  rendering context
     * @param excluded departing player whose connection must not receive the message
     * @return {@code true} when at least one chunk was delivered
     */
    boolean sendBroadcastExcept(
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

        UdpConnection departing = PlayerLookupUtils.getConnection(excluded).orElse(null);
        List<UdpConnection> onlineConnections = new ArrayList<>();
        for (IsoPlayer player : PlayerLookupUtils.getOnlinePlayers()) {
            PlayerLookupUtils.getConnection(player).ifPresent(onlineConnections::add);
        }
        List<UdpConnection> recipients = recipientsExcept(onlineConnections, departing);
        if (recipients.isEmpty()) {
            return false;
        }
        boolean sent = false;
        for (String chunk : chunks) {
            for (UdpConnection recipient : recipients) {
                if (ChatMessageUtils.sendMessage(recipient, chunk)) {
                    sent = true;
                }
            }
        }
        return sent;
    }

    /**
     * Sends one selected template privately to a player.
     *
     * @param player   recipient
     * @param key      diagnostic label
     * @param template message template
     * @param context  rendering context
     */
    void sendPrivate(IsoPlayer player, String key, MessageTemplate template, Map<String, String> context) {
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

    /**
     * Renders and delivers one already selected advertisement variant.
     *
     * @param template advertisement template
     * @param context  rendering context
     * @return aggregate delivery result for the rendered chunks
     */
    Delivery sendAdvertisement(MessageTemplate template, Map<String, String> context) {
        return deliver(render(template, context), broadcaster);
    }

    /**
     * Delivers rendered chunks and reports how many non-empty chunks were accepted.
     *
     * @param chunks rendered chat chunks; empty entries are ignored
     * @param sender delivery function returning {@code true} when a chunk was sent
     * @return {@link Delivery#COMPLETE} when every non-empty chunk was sent or there was none,
     *         {@link Delivery#PARTIAL} when only some were sent, or {@link Delivery#NONE} when all failed
     */
    static Delivery deliver(List<String> chunks, Predicate<String> sender) {
        if (chunks == null || chunks.isEmpty()) {
            return Delivery.COMPLETE;
        }

        int attempts = 0;
        int sent = 0;
        for (String chunk : chunks) {
            if (chunk == null || chunk.isEmpty()) {
                continue;
            }
            attempts++;
            if (sender.test(chunk)) {
                sent++;
            }
        }
        if (attempts == 0) {
            return Delivery.COMPLETE;
        }
        if (sent == 0) {
            return Delivery.NONE;
        }
        return sent == attempts ? Delivery.COMPLETE : Delivery.PARTIAL;
    }

    /**
     * Filters recipients by identity while preserving their original order.
     * <p>
     * Null entries, the excluded identity, and repeated occurrences of an already kept
     * identity are removed. Equal but distinct objects are kept.
     *
     * @param recipients recipients to filter, or {@code null}
     * @param excluded   identity to exclude, or {@code null}
     * @return filtered recipients in their original order
     */
    static <T> List<T> recipientsExcept(List<T> recipients, T excluded) {
        if (recipients == null || recipients.isEmpty()) {
            return List.of();
        }
        Set<T> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<T> filtered = new ArrayList<>(recipients.size());
        for (T recipient : recipients) {
            if (recipient == null || recipient == excluded || !seen.add(recipient)) {
                continue;
            }
            filtered.add(recipient);
        }
        return filtered;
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
            color = general.defaultColor();
        }
        if (color == null || color.isBlank()) {
            color = NATIVE_CHAT_COLOR;
        }
        String parsed = ChatTextParser.parse(rendered, general.colorsEnabled(), color);
        return TextChunker.split(parsed, TextChunker.MAX_MESSAGE_BYTES);
    }

    /**
     * Result of delivering a rendered message split into chat chunks.
     */
    enum Delivery {
        /**
         * Every non-empty chunk failed to send.
         */
        NONE,
        /**
         * Some non-empty chunks were sent and some failed.
         */
        PARTIAL,
        /**
         * Every non-empty chunk was sent, or there was nothing to send.
         */
        COMPLETE
    }
}
