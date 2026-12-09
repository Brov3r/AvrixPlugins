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

import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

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
    void picksOneNonRepeatingMotdVariantByDefault() {
        MessageService service = new MessageService(
                config(new MotdSettings(true, true, false, MESSAGES)),
                new VariantSelector(new Random(7L)));

        List<MessageTemplate> first = service.motdMessages();
        List<MessageTemplate> second = service.motdMessages();

        assertThat(first).hasSize(1);
        assertThat(second).hasSize(1);
        assertThat(first.getFirst().text()).isNotEqualTo(second.getFirst().text());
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
        assertThat(MessageService.normalizeDistanceFormat("%.2f")).isEqualTo("%.2f");
        assertThat(MessageService.normalizeDistanceFormat("tiles: %.0f")).isEqualTo("tiles: %.0f");
    }

    @Test
    void fallsBackFromInvalidOrLineBreakingDistanceFormats() {
        assertThat(MessageService.normalizeDistanceFormat("%q")).isEqualTo("%.1f");
        assertThat(MessageService.normalizeDistanceFormat("%d")).isEqualTo("%.1f");
        assertThat(MessageService.normalizeDistanceFormat("%n")).isEqualTo("%.1f");
        assertThat(MessageService.normalizeDistanceFormat("%.1f%n")).isEqualTo("%.1f");
        assertThat(MessageService.normalizeDistanceFormat(null)).isEqualTo("%.1f");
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
    void leaveRecipientsExcludeTheLeavingPlayer() {
        List<String> recipients = List.of("Alice", "Bob");

        assertThat(MessageService.recipientsExcept(recipients, "Alice")).containsExactly("Bob");
        assertThat(MessageService.recipientsExcept(null, "Alice")).isEmpty();
    }

    private static MessageService service(MotdSettings motd) {
        return new MessageService(config(motd), new VariantSelector());
    }

    private static RichMessagesConfig config(MotdSettings motd) {
        return new RichMessagesConfig(null, null, null, null, null, motd, null);
    }
}
