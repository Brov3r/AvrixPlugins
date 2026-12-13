package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.AdvertisementSettings;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class MessageServiceTest {
    private static final List<MessageTemplate> MESSAGES = List.of(
            new MessageTemplate("first", ""),
            new MessageTemplate("second", "")
    );

    @Test
    void sendsEveryMotdMessageWhenSendAllIsEnabled() {
        MessageService service = service(new MotdSettings(true, true, true, MESSAGES));

        assertThat(service.motdMessages()).containsExactlyElementsOf(MESSAGES);
    }

    @Test
    void sendsSingleMotdMessageWhenSendAllIsDisabled() {
        MessageService service = new MessageService(
                config(new MotdSettings(true, true, false, MESSAGES)),
                new VariantSelector(new Random(7L)));

        assertThat(service.motdMessages()).hasSize(1);
    }

    @Test
    void motdUsesPlayerOverride() {
        MessageTemplate playerMessage = new MessageTemplate("player", "");
        MessageService service = service(new MotdSettings(
                true,
                true,
                true,
                MESSAGES,
                List.of(new MessageOverride(
                        List.of("vip"),
                        List.of("Brov3r"),
                        List.of(playerMessage)
                ))
        ));

        assertThat(service.motdMessages(new PlayerIdentity("Brov3r", 1L, "vip")))
                .containsExactly(playerMessage);
    }

    @Test
    void motdUsesRoleOverrideWhenPlayerDoesNotMatch() {
        MessageTemplate roleMessage = new MessageTemplate("role", "");
        MessageService service = service(new MotdSettings(
                true,
                true,
                true,
                MESSAGES,
                List.of(new MessageOverride(
                        List.of("vip"),
                        List.of("SomeoneElse"),
                        List.of(roleMessage)
                ))
        ));

        assertThat(service.motdMessages(new PlayerIdentity("Brov3r", 1L, "vip")))
                .containsExactly(roleMessage);
    }

    @Test
    void disabledMotdSendsNothing() {
        MessageService service = service(new MotdSettings(false, true, true, MESSAGES));

        assertThat(service.motdMessages()).isEmpty();
    }

    @Test
    void normalisesValidDistanceFormats() {
        assertThat(MessageValidator.normalizeDistanceFormat("%.2f")).isEqualTo("%.2f");
        assertThat(MessageValidator.normalizeDistanceFormat("tiles: %.0f")).isEqualTo("tiles: %.0f");
    }

    @Test
    void fallsBackFromInvalidOrLineBreakingDistanceFormats() {
        assertThat(MessageValidator.normalizeDistanceFormat("%q")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%d")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%n")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%.1f%n")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat(null)).isEqualTo("%.1f");
    }

    @Test
    void ignoresAdsWhenTheAdvertisementSectionIsDisabled() {
        AtomicInteger broadcasts = new AtomicInteger();
        AdvertisementSettings advertisements = new AdvertisementSettings(
                false,
                10,
                5,
                "random",
                List.of(new MessageTemplate("advertisement", ""))
        );
        MessageService service = new MessageService(
                new RichMessagesConfig(null, null, null, null, null, null, advertisements),
                new VariantSelector(),
                text -> {
                    broadcasts.incrementAndGet();
                    return true;
                }
        );

        service.broadcastAdvertisement();

        assertThat(broadcasts).hasValue(0);
    }

    @Test
    void deliveryIsCompleteWhenEveryChunkIsSent() {
        assertThat(MessageDispatcher.deliver(List.of("one", "two"), chunk -> true))
                .isEqualTo(MessageDispatcher.Delivery.COMPLETE);
    }

    @Test
    void deliveryIsPartialWhenOnlySomeChunksAreSent() {
        assertThat(MessageDispatcher.deliver(List.of("one", "two"), "one"::equals))
                .isEqualTo(MessageDispatcher.Delivery.PARTIAL);
    }

    @Test
    void deliveryIsNoneWhenEveryChunkFails() {
        assertThat(MessageDispatcher.deliver(List.of("one", "two"), chunk -> false))
                .isEqualTo(MessageDispatcher.Delivery.NONE);
    }

    @Test
    void deliveryIsCompleteWhenThereAreNoNonEmptyChunks() {
        AtomicInteger attempts = new AtomicInteger();
        Predicate<String> reject = chunk -> {
            attempts.incrementAndGet();
            return false;
        };

        assertThat(MessageDispatcher.deliver(List.of(), reject)).isEqualTo(MessageDispatcher.Delivery.COMPLETE);
        assertThat(MessageDispatcher.deliver(List.of("", ""), reject)).isEqualTo(MessageDispatcher.Delivery.COMPLETE);
        assertThat(attempts).hasValue(0);
    }

    @Test
    void advertisementRetryReusesTheFailedVariantOnceAndRendersFreshContext() {
        AtomicBoolean ready = new AtomicBoolean(false);
        AtomicInteger online = new AtomicInteger(1);
        List<String> sent = new ArrayList<>();
        AdvertisementSettings advertisements = new AdvertisementSettings(
                true,
                10,
                5,
                "sequential",
                List.of(
                        new MessageTemplate("first <ONLINE>", ""),
                        new MessageTemplate("second <ONLINE>", "")
                )
        );
        MessageService service = new MessageService(
                new RichMessagesConfig(null, null, null, null, null, null, advertisements),
                new VariantSelector(),
                text -> {
                    sent.add(text);
                    return ready.get();
                }
        );
        Supplier<Map<String, String>> context = () -> Map.of("ONLINE", Integer.toString(online.get()));

        assertThat(service.tryBroadcastAdvertisement(false, context)).isFalse();

        online.set(2);
        ready.set(true);
        assertThat(service.tryBroadcastAdvertisement(true, context)).isTrue();

        online.set(3);
        assertThat(service.tryBroadcastAdvertisement(false, context)).isTrue();

        assertThat(sent).hasSize(3);
        assertThat(sent.get(0)).contains("first 1");
        assertThat(sent.get(1)).contains("first 2");
        assertThat(sent.get(2)).contains("second 3");
    }

    @Test
    void deathHandlingIsDisabledOnlyWhenBothSectionsAreOff() {
        RichMessagesConfig disabled = new RichMessagesConfig(
                null, null, null, new DeathSettings(false, true, List.of(), List.of(),
                List.of(), List.of()), null, null, null);
        RichMessagesConfig deathOnly = new RichMessagesConfig(
                null, null, null, new DeathSettings(true, true, List.of(), List.of(),
                List.of(), List.of()), null, null, null);
        RichMessagesConfig killOnly = new RichMessagesConfig(
                null, null, null, new DeathSettings(false, true, List.of(), List.of(),
                List.of(), List.of()), new MessageSection(true, List.of()), null, null);

        assertThat(MessageService.shouldHandleDeath(disabled)).isFalse();
        assertThat(MessageService.shouldHandleDeath(deathOnly)).isTrue();
        assertThat(MessageService.shouldHandleDeath(killOnly)).isTrue();
    }

    @Test
    void recipientsAreExcludedByIdentity() {
        String alice = new String("Alice");
        String equalAlice = new String("Alice");
        String anotherAlice = new String("Alice");
        String bob = new String("Bob");

        List<String> recipients = Arrays.asList(alice, equalAlice, bob, alice, null, equalAlice, anotherAlice);

        List<String> filtered = MessageDispatcher.recipientsExcept(recipients, alice);

        assertThat(filtered).containsExactly(equalAlice, bob, anotherAlice);
        assertThat(filtered.get(0)).isSameAs(equalAlice);
        assertThat(filtered.get(1)).isSameAs(bob);
        assertThat(filtered.get(2)).isSameAs(anotherAlice);
        assertThat(MessageDispatcher.recipientsExcept(null, alice)).isEmpty();
    }

    private static MessageService service(MotdSettings motd) {
        return new MessageService(config(motd), new VariantSelector());
    }

    private static RichMessagesConfig config(MotdSettings motd) {
        return new RichMessagesConfig(null, null, null, null, null, motd, null);
    }
}
