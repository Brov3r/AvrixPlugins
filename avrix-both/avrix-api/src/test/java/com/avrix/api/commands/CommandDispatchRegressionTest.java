package com.avrix.api.commands;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.permissions.ExtendedRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CommandDispatchRegressionTest {
    private final Object owner = new Object();
    private final Object otherOwner = new Object();

    @AfterEach
    void unregisterCommands() {
        CommandManager.unregisterAll(owner);
        CommandManager.unregisterAll(otherOwner);
    }

    @Test
    void leavesVanillaApostrophesUntouchedEvenWithACustomPrefixedNamesake() {
        CommandManager.register(owner, new Reply("custom"), metadata("servermsg", "!", "avrix-message"));
        List<String> failures = new ArrayList<>();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.COMMAND_FAILURE)
            void onFailure(CommandContext context, String command, String message, Throwable cause) {
                failures.add(command);
            }
        };
        EventManager.register(listener);
        try {
            assertThat(CommandManager.handleCommand("servermsg Don't restart", null)).isNull();
            assertThat(CommandManager.dispatchCommand("servermsg Don't restart", CommandSource.rcon())).isNull();
            assertThat(failures).isEmpty();
            assertThat(CommandManager.dispatchCommand("!servermsg \"Don't restart\"", CommandSource.rcon()))
                    .isEqualTo("custom:RCON:Don't restart");
        } finally {
            EventManager.unregister(listener);
        }
    }

    @Test
    void prefixedDispatchLeavesSlashCommandsAndUnmatchedInputWithoutResolvingSource() {
        CommandManager.register(owner, new Reply("slash"), metadata("avrix-packet-only", "/", "avrix-packet-alias"));
        CommandManager.register(owner, new Reply("custom"), metadata("avrix-prefix-hit", "!", "avrix-prefix-alias"));
        Supplier<CommandSource> unexpectedSource = () -> {
            throw new AssertionError("Delegated input must not resolve the command source");
        };

        assertThat(CommandManager.dispatchPrefixedCommand("/servermsg Don't restart", true, unexpectedSource))
                .isNull();
        assertThat(CommandManager.dispatchPrefixedCommand("/avrix-packet-only", true, unexpectedSource)).isNull();
        assertThat(CommandManager.dispatchPrefixedCommand("!avrix-prefix-miss", true, unexpectedSource)).isNull();
        assertThat(CommandManager.dispatchPrefixedCommand("avrix-packet-only", false, unexpectedSource)).isNull();
        assertThat(CommandManager.dispatchPrefixedCommand("/avrix-packet-only", false, CommandSource::serverConsole))
                .isEqualTo("slash:CONSOLE:");
    }

    @Test
    void prefixedDispatchPublishesExecuteBeforeHandlerAndSuccessAfterIt() {
        DispatchTrace trace = new DispatchTrace();
        CommandSource source = CommandSource.rcon();
        CommandManager.register(owner, context -> {
            trace.steps.add("handler");
            return "Accepted " + context.getString(0, "") + " with count " + context.getInt(1, 0);
        }, metadata("avrix-prefix-run", "!", "avrix-prefix-echo"));

        String input = "  !AVRIX-PREFIX-ECHO \"Miss Bekket\" 7  ";
        EventManager.register(trace);
        try {
            String result = CommandManager.dispatchPrefixedCommand(input, true, () -> {
                trace.steps.add("source");
                return source;
            });

            assertThat(result).isEqualTo("Accepted Miss Bekket with count 7");
            assertThat(trace.steps).containsExactly("source", "execute", "handler", "success");
            assertInvocation(trace.execution, source, input, "!avrix-prefix-echo", "Miss Bekket", "7");
            assertInvocation(trace.success.invocation(), source, input, "!avrix-prefix-echo", "Miss Bekket", "7");
            assertThat(trace.success.result()).isEqualTo(result);
            assertThat(trace.success.elapsedMs()).isNotNull().isGreaterThanOrEqualTo(0L);
        } finally {
            EventManager.unregister(trace);
        }
    }

    @Test
    void prefixedDispatchPublishesFailureWithTheHandlerExceptionAndNoSuccess() {
        DispatchTrace trace = new DispatchTrace();
        CommandSource source = CommandSource.serverConsole();
        IllegalStateException cause = new IllegalStateException("Gate storage is unavailable");
        CommandManager.register(owner, context -> {
            trace.steps.add("handler");
            throw cause;
        }, metadata("avrix-prefix-fail", "#", "avrix-prefix-abort"));

        String input = "#avrix-prefix-fail \"east gate\"";
        EventManager.register(trace);
        try {
            String result = CommandManager.dispatchPrefixedCommand(input, true, () -> source);

            assertThat(result).isNotBlank().doesNotContain(cause.getMessage());
            assertThat(trace.steps).containsExactly("execute", "handler", "failure");
            assertInvocation(trace.execution, source, input, "#avrix-prefix-fail", "east gate");
            assertInvocation(trace.failure.invocation(), source, input, "#avrix-prefix-fail", "east gate");
            assertThat(trace.failure.reason()).isEqualTo(result);
            assertThat(trace.failure.error()).isSameAs(cause);
        } finally {
            EventManager.unregister(trace);
        }
    }

    @Test
    void resolvesTargetedHelpUsingAFullAliasAndRespectsServerAccess() {
        CommandManager.register(owner, new Reply("one"), CommandMetadata.builder()
                .name("avrix-lookup")
                .prefix("!")
                .aliases("avrix-find-it")
                .description("Look up an entry")
                .usage("!avrix-lookup \"name\"")
                .permission("commands.regression.lookup")
                .build());
        CommandManager.register(owner, new Reply("two"), metadata("avrix-lookup", "#", "avrix-find-it"));

        assertThat(CommandManager.describeTargetedHelp("/help !avrix-find-it", CommandSource.serverConsole()))
                .isEqualTo("!avrix-lookup : Look up an entry — !avrix-lookup \"name\"");
        assertThat(CommandManager.describeTargetedHelp("help \"#avrix-find-it\"", CommandSource.rcon()))
                .isEqualTo("#avrix-lookup");
        assertThat(CommandManager.describeTargetedHelp("help avrix-find-it", CommandSource.serverConsole())).isNull();
        assertThat(CommandManager.describeTargetedHelp("help !avrix-find-it extra", CommandSource.serverConsole()))
                .isNull();

        ExtendedRole role = new ExtendedRole("lookup-tester");
        role.addCapability(Capability.LoginOnServer);
        UdpConnection connection = mock(UdpConnection.class);
        IsoPlayer player = mock(IsoPlayer.class);
        when(connection.getRole()).thenReturn(role);
        when(player.getRole()).thenReturn(role);
        CommandSource source = CommandSource.player(connection, player);
        assertThat(CommandManager.describeTargetedHelp("help !avrix-find-it", source)).isNull();
        role.addPermission("commands.regression.lookup");
        assertThat(CommandManager.describeTargetedHelp("help !avrix-find-it", source)).contains("Look up an entry");
    }

    @Test
    void sameClassCannotTakeAnotherRegistrationsAliasOrPrimaryTrigger() {
        CommandManager.register(owner, new Reply("first"), metadata("avrix-first", "!", "avrix-shared"));
        CommandManager.register(otherOwner, new Reply("second"), metadata("avrix-second", "!", "avrix-shared"));
        CommandManager.register(otherOwner, new Reply("alias steal"), metadata("avrix-shared", "!", "avrix-stolen"));
        CommandManager.register(otherOwner, new Reply("owner steal"), metadata("avrix-first", "!", "avrix-new"));

        assertThat(CommandManager.getDescriptor("!avrix-shared").name()).isEqualTo("avrix-first");
        assertThat(CommandManager.getDescriptor("!avrix-second").aliases()).isEmpty();
        assertThat(CommandManager.getDescriptor("!avrix-stolen")).isNull();
        assertThat(CommandManager.getDescriptor("!avrix-new")).isNull();
        CommandManager.unregisterAll(otherOwner);
        assertThat(CommandManager.handleCommand("!avrix-shared", null)).isEqualTo("first:CONSOLE:");
    }

    @Test
    void ownerRemovalPublishesAfterRemovingAllItsTriggersAndPrefixes() {
        CommandManager.register(owner, new Reply("first"), metadata("avrix-one", "!~", "avrix-primary"));
        CommandManager.register(owner, new Reply("second"), metadata("avrix-two", "#~", "avrix-secondary"));
        CommandManager.register(otherOwner, new Reply("remaining"), metadata("avrix-three", "!~", "avrix-other"));
        List<Set<String>> commands = new ArrayList<>();
        List<Set<String>> prefixes = new ArrayList<>();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.COMMAND_UNREGISTERED)
            void onUnregistered(CommandDescriptor descriptor) {
                commands.add(CommandManager.getCommands().keySet());
                prefixes.add(CommandManager.getPrefixes());
            }
        };
        EventManager.register(listener);
        try {
            CommandManager.unregisterAll(owner);
        } finally {
            EventManager.unregister(listener);
        }

        assertThat(commands).hasSize(2).allSatisfy(triggers -> assertThat(triggers)
                .contains("!~avrix-three", "!~avrix-other")
                .doesNotContain("!~avrix-one", "!~avrix-primary", "#~avrix-two", "#~avrix-secondary"));
        assertThat(prefixes).hasSize(2).allSatisfy(active -> assertThat(active).contains("!~").doesNotContain("#~"));
    }

    @Test
    void concurrentRegistrationsAssignAConflictingAliasToOnlyOnePrimaryCommand() throws Exception {
        CyclicBarrier ready = new CyclicBarrier(2);
        AtomicInteger synchronizedWriters = new AtomicInteger();
        Command command = new Command() {
            @Override
            public Map<String, Subcommand> subcommands() {
                try {
                    ready.await(5, TimeUnit.SECONDS);
                    synchronizedWriters.incrementAndGet();
                    return Map.of();
                } catch (Exception ex) {
                    throw new IllegalStateException("Registration did not reach the barrier", ex);
                }
            }

            @Override
            public String execute(CommandContext context) {
                return "registered";
            }
        };
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> first = executor.submit(() -> CommandManager.register(
                    owner, command, metadata("avrix-race-one", "!", "avrix-race-alias")));
            Future<?> second = executor.submit(() -> CommandManager.register(
                    otherOwner, command, metadata("avrix-race-two", "!", "avrix-race-alias")));
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }

        assertThat(synchronizedWriters.get()).isEqualTo(2);
        CommandDescriptor alias = CommandManager.getDescriptor("!avrix-race-alias");
        assertThat(alias).isNotNull();
        assertThat(List.of(CommandManager.getDescriptor("!avrix-race-one"),
                CommandManager.getDescriptor("!avrix-race-two")))
                .filteredOn(descriptor -> descriptor.aliases().contains("avrix-race-alias"))
                .containsExactly(alias);
    }

    @Test
    void clientRoleUsesNativeCapabilitiesWithoutTrustingLocalPermissionNodes() {
        String permission = "commands.regression.local";
        CommandManager.register(owner, new Reply("server-only grant"), CommandMetadata.builder()
                .name("avrix-node-check").permission(permission).build());
        CommandManager.register(owner, new Reply("capability"), CommandMetadata.builder()
                .name("avrix-cap-check").permission(permission).capability(Capability.AdminChat).build());
        ExtendedRole role = new ExtendedRole("command-tester");
        role.addPermission(permission);
        role.addCapability(Capability.AdminChat);
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getRole()).thenReturn(role);
        UdpConnection connection = mock(UdpConnection.class);

        assertThat(CommandManager.handleClientCommand("/avrix-node-check", player))
                .isEqualTo(CommandMessages.noPermission());
        assertThat(CommandManager.handleClientCommand("/avrix-cap-check", player)).isEqualTo("capability:CLIENT:");
        assertThat(CommandManager.dispatchCommand("/avrix-node-check", CommandSource.player(connection, player)))
                .isEqualTo("server-only grant:PLAYER:");
        assertThat(CommandManager.handleCommand("/avrix-node-check", connection))
                .isEqualTo(CommandMessages.noPermission());
    }

    private static CommandMetadata metadata(String name, String prefix, String alias) {
        return CommandMetadata.builder().name(name).prefix(prefix).aliases(alias).build();
    }

    private static void assertInvocation(
            Invocation invocation, CommandSource source, String rawInput, String path, String... args
    ) {
        assertThat(invocation.path()).isEqualTo(path);
        assertThat(invocation.context().source()).isEqualTo(source);
        assertThat(invocation.context().senderName()).isEqualTo(source.senderName());
        assertThat(invocation.context().rawCommand()).isEqualTo(rawInput);
        assertThat(invocation.context().args()).containsExactly(args);
    }

    private record Invocation(CommandContext context, String path) {
    }

    private record Success(Invocation invocation, String result, Long elapsedMs) {
    }

    private record Failure(Invocation invocation, String reason, Throwable error) {
    }

    private static final class DispatchTrace {
        private final List<String> steps = new ArrayList<>();
        private Invocation execution;
        private Success success;
        private Failure failure;

        @SubscribeEvent("Avrix_CommandExecute")
        void onExecute(CommandContext context, String path) {
            steps.add("execute");
            execution = new Invocation(context, path);
        }

        @SubscribeEvent("Avrix_CommandSuccess")
        void onSuccess(CommandContext context, String path, String result, Long elapsedMs) {
            steps.add("success");
            success = new Success(new Invocation(context, path), result, elapsedMs);
        }

        @SubscribeEvent("Avrix_CommandFailure")
        void onFailure(CommandContext context, String path, String reason, Throwable error) {
            steps.add("failure");
            failure = new Failure(new Invocation(context, path), reason, error);
        }
    }

    private record Reply(String label) implements Command {
        @Override
        public String execute(CommandContext context) {
            return label + ":" + context.source().type() + ":" + String.join(" ", context.args());
        }
    }
}
