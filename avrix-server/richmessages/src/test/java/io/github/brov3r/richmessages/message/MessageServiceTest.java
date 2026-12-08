package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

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

    private static MessageService service(MotdSettings motd) {
        return new MessageService(config(motd), new VariantSelector());
    }

    private static RichMessagesConfig config(MotdSettings motd) {
        return new RichMessagesConfig(null, null, null, null, null, motd, null);
    }
}
