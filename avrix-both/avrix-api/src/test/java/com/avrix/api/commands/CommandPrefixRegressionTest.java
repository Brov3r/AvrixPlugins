package com.avrix.api.commands;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Regression tests for custom command prefixes, subcommand metadata, and public registry snapshots.
 */
@DisplayName("Command Prefix Regression Tests")
class CommandPrefixRegressionTest {

    private final Object owner = new Object();

    @AfterEach
    void tearDown() {
        CommandManager.unregisterAll(owner);
    }

    @Test
    @DisplayName("Should expose isCommandRegistered only for actual registered triggers")
    void shouldDetectOnlyRegisteredCommands() {
        CommandManager.register(owner, new TestCommand("ok"), CommandMetadata.builder()
                .name("known")
                .prefix("!")
                .aliases("k")
                .build());

        assertThat(CommandManager.isCommandRegistered("!known")).isTrue();
        assertThat(CommandManager.isCommandRegistered("!k")).isTrue();
        assertThat(CommandManager.isCommandRegistered("!unknown")).isFalse();
        assertThat(CommandManager.isCommandRegistered("!")).isFalse();
        assertThat(CommandManager.isCommandRegistered("!   ")).isFalse();
        assertThat(CommandManager.isCommandRegistered("known")).isFalse();
        assertThat(CommandManager.handleCommand("!unknown", null)).isNull();
    }

    @Test
    @DisplayName("Should execute a client-registered custom command with a local source")
    void shouldDispatchClientRegisteredCustomCommand() {
        CommandManager.register(owner, new TestCommand("client"), CommandMetadata.builder()
                .name("clientcmd")
                .prefix("!")
                .build());

        IsoPlayer player = Mockito.mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn("LocalPlayer");

        assertThat(CommandManager.isCommandRegistered("!clientcmd")).isTrue();
        assertThat(CommandManager.handleClientCommand("!clientcmd", player)).isEqualTo("client");
    }

    @Test
    @DisplayName("Should execute a client-registered default command locally")
    void shouldDispatchClientRegisteredDefaultCommand() {
        CommandManager.register(owner, new TestCommand("client-default"), CommandMetadata.builder()
                .name("clientdefault")
                .build());

        IsoPlayer player = Mockito.mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn("LocalPlayer");

        assertThat(CommandManager.isCommandRegistered("/clientdefault")).isTrue();
        assertThat(CommandManager.handleClientCommand("/clientdefault", player)).isEqualTo("client-default");
    }

    @Test
    @DisplayName("Should keep a registered malformed command away from the chat fallback")
    void shouldDetectRegisteredCommandWithMalformedArguments() {
        CommandManager.register(owner, new TestCommand("ok"), CommandMetadata.builder()
                .name("known")
                .prefix("!")
                .build());

        assertThat(CommandManager.isCommandRegistered("!known \"unclosed")).isTrue();
    }

    @Test
    @DisplayName("Should keep a shared prefix until its last command is unregistered")
    void shouldSharePrefixBetweenCommands() {
        CommandManager.register(owner, new TestCommand("one"), CommandMetadata.builder()
                .name("one")
                .prefix("!")
                .build());
        CommandManager.register(owner, new TestCommand("two"), CommandMetadata.builder()
                .name("two")
                .prefix("!")
                .build());

        CommandManager.unregister("!one");

        assertThat(CommandManager.getPrefixes()).contains("!");
        assertThat(CommandManager.handleCommand("!two", null)).isEqualTo("two");

        CommandManager.unregister("!two");

        assertThat(CommandManager.getPrefixes()).doesNotContain("!");
    }

    @Test
    @DisplayName("Should reject command aliases containing whitespace")
    void shouldRejectCommandAliasesWithWhitespace() {
        CommandManager.register(owner, new TestCommand("ok"), CommandMetadata.builder()
                .name("aliases")
                .prefix("!")
                .aliases("bad alias", "good")
                .build());

        CommandDescriptor descriptor = CommandManager.getDescriptor("!aliases");

        assertThat(descriptor).isNotNull();
        assertThat(descriptor.aliases()).containsExactly("good");
        assertThat(CommandManager.isCommandRegistered("!bad alias")).isFalse();
        assertThat(CommandManager.handleCommand("!bad alias", null)).isNull();
    }

    @Test
    @DisplayName("Should reject subcommand aliases containing whitespace")
    void shouldRejectSubcommandAliasesWithWhitespace() {
        CommandManager.register(owner, new SubcommandCommand(), CommandMetadata.builder()
                .name("subalias")
                .prefix("!")
                .build());

        SubcommandDescriptor descriptor = CommandManager.getDescriptor("!subalias")
                .subcommandDetails()
                .get("run");

        assertThat(descriptor).isNotNull();
        assertThat(descriptor.aliases()).containsExactly("go");
        assertThat(CommandManager.handleCommand("!subalias go", null)).isEqualTo("sub");
        assertThat(CommandManager.handleCommand("!subalias bad alias", null)).isEqualTo("root");
    }

    @Test
    @DisplayName("Should isolate a subcommand whose metadata cannot be read")
    void shouldSkipBrokenSubcommandMetadata() {
        CommandManager.register(owner, new PartialSubcommandCommand(), CommandMetadata.builder()
                .name("submeta")
                .prefix("!")
                .build());

        CommandDescriptor descriptor = CommandManager.getDescriptor("!submeta");

        assertThat(descriptor).isNotNull();
        assertThat(descriptor.subcommands()).containsExactly("healthy");
        assertThat(descriptor.subcommandDetails()).containsOnlyKeys("healthy");
        assertThat(CommandManager.handleCommand("!submeta healthy", null)).isEqualTo("healthy");
        assertThat(CommandManager.handleCommand("!submeta broken", null)).isEqualTo("root");
    }

    @Test
    @DisplayName("Should keep both commands accessible when public keys collide")
    void shouldExposeCollidingPublicKeysWithoutLosingCommands() {
        CommandManager.register(owner, new TestCommand("default"), CommandMetadata.builder()
                .name("!mapcollision")
                .build());
        CommandManager.register(owner, new TestCommand("custom"), CommandMetadata.builder()
                .name("mapcollision")
                .prefix("!")
                .build());

        assertThat(CommandManager.getDescriptors()).containsKeys("!mapcollision", "/!mapcollision");
        assertThat(CommandManager.getDescriptors().get("!mapcollision").prefix()).isEqualTo("!");
        assertThat(CommandManager.getDescriptors().get("/!mapcollision").prefix()).isEqualTo("/");
        assertThat(CommandManager.getCommands()).containsKeys("!mapcollision", "/!mapcollision");
        assertThat(CommandManager.getPrimaryCommands()).containsKeys("!mapcollision", "/!mapcollision");
        assertThat(CommandManager.handleCommand("!mapcollision", null)).isEqualTo("custom");
        assertThat(CommandManager.handleCommand("/!mapcollision", null)).isEqualTo("default");
    }

    @Test
    @DisplayName("Should resolve a legacy default command whose name starts with a custom prefix")
    void shouldFallBackToLegacyDefaultCommandName() {
        CommandManager.register(owner, new TestCommand("literal"), CommandMetadata.builder()
                .name("!literal")
                .build());
        CommandManager.register(owner, new TestCommand("activator"), CommandMetadata.builder()
                .name("activator")
                .prefix("!")
                .build());

        assertThat(CommandManager.getDescriptor("!literal")).isNotNull();
        assertThat(CommandManager.getDescriptor("!literal").prefix()).isEqualTo("/");
        assertThat(CommandManager.handleCommand("!literal", null)).isEqualTo("literal");
        assertThat(CommandManager.isCommandRegistered("!literal")).isFalse();

        CommandManager.unregister("!literal");

        assertThat(CommandManager.getDescriptor("!literal")).isNull();
    }

    @Test
    @DisplayName("Should resolve ambiguous unprefixed identifiers only through prefixes")
    void shouldRejectAmbiguousUnprefixedIdentifiers() {
        CommandManager.register(owner, new TestCommand("one"), CommandMetadata.builder()
                .name("ambiguous")
                .prefix("!")
                .build());
        CommandManager.register(owner, new TestCommand("two"), CommandMetadata.builder()
                .name("ambiguous")
                .prefix("#")
                .build());

        assertThat(CommandManager.getDescriptor("ambiguous")).isNull();
        assertThat(CommandManager.getDescriptor("!ambiguous")).isNotNull();
        assertThat(CommandManager.getDescriptor("#ambiguous")).isNotNull();
    }

    @Test
    @DisplayName("Should keep aliases independent per prefix")
    void shouldKeepAliasesIndependentPerPrefix() {
        CommandManager.register(owner, new TestCommand("default"), CommandMetadata.builder()
                .name("defaultcmd")
                .aliases("sharedalias")
                .build());
        CommandManager.register(owner, new TestCommand("custom"), CommandMetadata.builder()
                .name("customcmd")
                .prefix("!")
                .aliases("sharedalias")
                .build());

        assertThat(CommandManager.handleCommand("/sharedalias", null)).isEqualTo("default");
        assertThat(CommandManager.handleCommand("!sharedalias", null)).isEqualTo("custom");
    }

    @Test
    @DisplayName("Should replace the same class with the same name and prefix")
    void shouldReplaceSameClassAndTrigger() {
        CommandManager.register(owner, new TestCommand("first"), CommandMetadata.builder()
                .name("reload")
                .prefix("!")
                .build());
        CommandManager.register(owner, new TestCommand("second"), CommandMetadata.builder()
                .name("reload")
                .prefix("!")
                .build());

        assertThat(CommandManager.handleCommand("!reload", null)).isEqualTo("second");
        assertThat(CommandManager.getDescriptors()).containsKey("!reload");
    }

    @Test
    @DisplayName("Should keep the legacy CommandDescriptor constructor compatible")
    void shouldKeepLegacyDescriptorConstructor() {
        CommandDescriptor descriptor = new CommandDescriptor(
                "heal",
                Set.of("hp"),
                "description",
                "usage",
                CommandScope.BOTH,
                List.of("avrix.heal"),
                List.of(Capability.AddItem),
                5,
                TimeUnit.SECONDS,
                Set.of("starter")
        );

        assertThat(descriptor.prefix()).isEqualTo(CommandManager.DEFAULT_PREFIX);
        assertThat(descriptor.subcommands()).containsExactly("starter");
        assertThat(descriptor.subcommandDetails()).isEmpty();
    }

    @Test
    @DisplayName("Should apply CommandMetadata builder defaults and validate the name")
    void shouldApplyMetadataBuilderDefaults() {
        CommandMetadata metadata = CommandMetadata.builder().name("defaults").build();

        assertThat(metadata.prefix()).isEqualTo(CommandManager.DEFAULT_PREFIX);
        assertThat(metadata.scope()).isEqualTo(CommandScope.BOTH);
        assertThat(metadata.cooldownUnit()).isEqualTo(TimeUnit.SECONDS);
        assertThatThrownBy(() -> CommandMetadata.builder().build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name must be set");
    }

    private static final class TestCommand implements Command {
        private final String response;

        private TestCommand(String response) {
            this.response = response;
        }

        @Override
        public String execute(CommandContext context) {
            return response;
        }
    }

    private static final class SubcommandCommand implements Command {
        @Override
        public Map<String, Subcommand> subcommands() {
            return Map.of("run", new Subcommand() {
                @Override
                public String[] aliases() {
                    return new String[]{"bad alias", "go"};
                }

                @Override
                public String execute(CommandContext context) {
                    return "sub";
                }
            });
        }

        @Override
        public String execute(CommandContext context) {
            return "root";
        }
    }

    private static final class PartialSubcommandCommand implements Command {
        @Override
        public Map<String, Subcommand> subcommands() {
            return Map.of(
                    "broken", new Subcommand() {
                        @Override
                        public String[] permission() {
                            throw new IllegalStateException("broken metadata");
                        }

                        @Override
                        public String execute(CommandContext context) {
                            return "broken";
                        }
                    },
                    "healthy", new Subcommand() {
                        @Override
                        public String execute(CommandContext context) {
                            return "healthy";
                        }
                    }
            );
        }

        @Override
        public String execute(CommandContext context) {
            return "root";
        }
    }
}
