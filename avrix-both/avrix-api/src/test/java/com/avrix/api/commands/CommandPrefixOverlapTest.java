package com.avrix.api.commands;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression tests for overlapping default names, custom prefixes, and trigger cleanup.
 */
class CommandPrefixOverlapTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandPrefixOverlapTest.class);
    private static final long NANOS_PER_MICRO = 1_000L;
    private static final int LOAD_COMMANDS = 2_000;
    private static final Command LOAD_COMMAND = context -> "ok";

    private final Object owner = new Object();

    @AfterEach
    void unregisterCommands() {
        CommandManager.unregisterAll(owner);
    }

    @Test
    @DisplayName("Keeps a default name and a custom trigger with the same spelling apart")
    void keepsDefaultNameAndCustomPrefixOverlap() {
        Command defaultCommand = context -> "default";
        Command customCommand = context -> "custom";

        CommandManager.register(owner, defaultCommand, CommandMetadata.builder()
                .name("@foo")
                .aliases("defaultalias", "@bar")
                .description("default-help")
                .build());
        CommandManager.register(owner, customCommand, CommandMetadata.builder()
                .name("foo")
                .prefix("@")
                .aliases("customalias", "bar")
                .description("custom-help")
                .build());

        assertThat(CommandManager.getCommands()).containsKeys(
                "/@foo", "@foo", "defaultalias", "@customalias", "/@bar", "@bar");
        assertThat(CommandManager.getCommands().get("/@foo")).isSameAs(defaultCommand);
        assertThat(CommandManager.getCommands().get("@foo")).isSameAs(customCommand);
        assertThat(CommandManager.getCommands().get("/@bar")).isSameAs(defaultCommand);
        assertThat(CommandManager.getCommands().get("@bar")).isSameAs(customCommand);
        assertThat(CommandManager.getPrimaryCommands()).containsKeys("/@foo", "@foo");
        assertThat(CommandManager.getPrimaryCommands().get("/@foo")).isSameAs(defaultCommand);
        assertThat(CommandManager.getPrimaryCommands().get("@foo")).isSameAs(customCommand);
        assertThat(CommandManager.getDescriptors()).containsKeys("/@foo", "@foo");
        assertThat(CommandManager.getDescriptors().get("/@foo").prefix()).isEqualTo("/");
        assertThat(CommandManager.getDescriptors().get("@foo").prefix()).isEqualTo("@");
        assertThat(CommandManager.getDescriptor("/@foo").aliases())
                .containsExactlyInAnyOrder("defaultalias", "@bar");
        assertThat(CommandManager.getDescriptor("@foo").aliases())
                .containsExactlyInAnyOrder("customalias", "bar");
        assertThat(CommandManager.getDescriptor("defaultalias").name()).isEqualTo("@foo");
        assertThat(CommandManager.getDescriptor("@customalias").name()).isEqualTo("foo");
        assertThat(CommandManager.getDescriptor("/@bar").prefix()).isEqualTo("/");
        assertThat(CommandManager.getDescriptor("@bar").prefix()).isEqualTo("@");
        assertThat(CommandManager.isCommandRegistered("/@foo")).isTrue();
        assertThat(CommandManager.isCommandRegistered("@foo")).isTrue();

        ExecutePaths trace = new ExecutePaths();
        EventManager.register(trace);
        try {
            assertThat(CommandManager.handleCommand("/@foo", null)).isEqualTo("default");
            assertThat(CommandManager.handleCommand("@foo", null)).isEqualTo("custom");
            assertThat(trace.paths).containsExactly("/@foo", "@foo");
            assertThat(CommandManager.handleCommand("defaultalias", null)).isEqualTo("default");
            assertThat(CommandManager.handleCommand("@customalias", null)).isEqualTo("custom");
            assertThat(CommandManager.handleCommand("/@bar", null)).isEqualTo("default");
            assertThat(CommandManager.handleCommand("@bar", null)).isEqualTo("custom");
        } finally {
            EventManager.unregister(trace);
        }

        String help = CommandHelpPages.render(null, CommandSource.serverConsole(), List.of());

        assertThat(help)
                .contains("* /@foo : default-help")
                .contains("* @foo : custom-help");
    }

    @Test
    @DisplayName("Publishes the registered trigger when a longer custom prefix overlaps")
    void publishesRegisteredTriggerWhenLongerPrefixOverlaps() {
        CommandManager.register(owner, context -> "buy", CommandMetadata.builder()
                .name("buy")
                .prefix("!")
                .aliases("bargain")
                .build());
        CommandManager.register(owner, context -> "plus", CommandMetadata.builder()
                .name("buy")
                .prefix("!+")
                .build());
        CommandManager.register(owner, context -> "probe", CommandMetadata.builder()
                .name("probe")
                .prefix("!b")
                .build());

        ExecutePaths trace = new ExecutePaths();
        EventManager.register(trace);
        try {
            assertThat(CommandManager.getPrefixes()).contains("!", "!+", "!b");
            assertThat(CommandManager.handleCommand("!buy", null)).isEqualTo("buy");
            assertThat(CommandManager.handleCommand("!bargain", null)).isEqualTo("buy");
            assertThat(CommandManager.handleCommand("!+buy", null)).isEqualTo("plus");
            assertThat(trace.paths).containsExactly("!buy", "!bargain", "!+buy");
        } finally {
            EventManager.unregister(trace);
        }
    }

    @Test
    @DisplayName("Resolves a complete trigger that is also an active prefix")
    void resolvesCompleteTriggerThatIsAlsoActivePrefix() {
        CommandManager.register(owner, context -> "exact:" + context.joinArgs(0), CommandMetadata.builder()
                .name("b")
                .prefix("!")
                .build());
        CommandManager.register(owner, context -> "prefix:" + context.joinArgs(0), CommandMetadata.builder()
                .name("uy")
                .prefix("!b")
                .build());

        ExecutePaths trace = new ExecutePaths();
        EventManager.register(trace);
        try {
            assertThat(CommandManager.getPrefixes()).contains("!", "!b");
            assertThat(CommandManager.getDescriptor("!b").prefix()).isEqualTo("!");
            assertThat(CommandManager.handleCommand("!b", null)).isEqualTo("exact:");
            assertThat(CommandManager.handleCommand("!b arg", null)).isEqualTo("exact:arg");
            assertThat(CommandManager.handleCommand("!buy", null)).isEqualTo("prefix:");
            assertThat(trace.paths).containsExactly("!b", "!b", "!buy");
        } finally {
            EventManager.unregister(trace);
        }
    }

    @Test
    @DisplayName("Bulk unregister removes primary triggers and aliases without changing old snapshots")
    void bulkUnregisterRemovesEveryTriggerAndAlias() {
        List<String> identifiers = new ArrayList<>(LOAD_COMMANDS);
        Set<String> publicKeys = new HashSet<>(LOAD_COMMANDS * 2);
        Set<String> primaryKeys = new HashSet<>(LOAD_COMMANDS);
        AtomicInteger unregistered = new AtomicInteger();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.COMMAND_UNREGISTERED)
            void onUnregistered(CommandDescriptor descriptor) {
                unregistered.incrementAndGet();
            }
        };

        Map<String, Command> staleSnapshot;
        int staleSize;
        int staleCommands;
        int stalePrimary;
        int staleDescriptors;
        int events;
        long elapsedUs;

        EventManager.register(listener);
        try {
            for (int index = 0; index < LOAD_COMMANDS; index++) {
                boolean custom = index % 2 == 0;
                String name = (custom ? "loadoverlapcustom" : "loadoverlapdefault") + index;
                String alias = (custom ? "loadoverlaptag" : "loadoverlapalias") + index;
                CommandMetadata.Builder builder = CommandMetadata.builder().name(name).aliases(alias);
                if (custom) {
                    builder.prefix("!");
                }
                CommandManager.register(owner, LOAD_COMMAND, builder.build());

                String primaryKey = custom ? "!" + name : name;
                String aliasKey = custom ? "!" + alias : alias;
                primaryKeys.add(primaryKey);
                publicKeys.add(primaryKey);
                publicKeys.add(aliasKey);
                if (custom) {
                    identifiers.add(index % 4 == 0 ? primaryKey : aliasKey);
                } else {
                    identifiers.add(index % 4 == 1 ? primaryKey : aliasKey);
                }
            }

            assertThat(CommandManager.getCommands().keySet()).containsAll(publicKeys);
            assertThat(CommandManager.getPrimaryCommands().keySet()).containsAll(primaryKeys);

            staleSnapshot = CommandManager.getCommands();
            staleSize = staleSnapshot.size();
            assertThat(staleSnapshot.keySet()).containsAll(publicKeys);

            long start = System.nanoTime();
            for (String identifier : identifiers) {
                CommandManager.unregister(identifier);
            }
            elapsedUs = elapsedMicros(start);

            events = unregistered.get();
            staleCommands = countPresent(CommandManager.getCommands(), publicKeys);
            stalePrimary = countPresent(CommandManager.getPrimaryCommands(), primaryKeys);
            staleDescriptors = countPresent(CommandManager.getDescriptors(), primaryKeys);
            LOGGER.info("COMMAND_REMOVE count={} elapsedUs={}", LOAD_COMMANDS, elapsedUs);
        } finally {
            EventManager.unregister(listener);
            CommandManager.unregisterAll(owner);
        }

        assertThat(events).isEqualTo(LOAD_COMMANDS);
        assertThat(staleCommands).isZero();
        assertThat(stalePrimary).isZero();
        assertThat(staleDescriptors).isZero();
        assertThat(staleSnapshot).hasSize(staleSize);
        assertThat(staleSnapshot.keySet()).containsAll(publicKeys);
    }

    private static int countPresent(Map<String, ?> snapshot, Set<String> keys) {
        int present = 0;
        for (String key : keys) {
            if (snapshot.containsKey(key)) {
                present++;
            }
        }
        return present;
    }

    private static long elapsedMicros(long startNanos) {
        return (System.nanoTime() - startNanos) / NANOS_PER_MICRO;
    }

    private static final class ExecutePaths {
        private final List<String> paths = new ArrayList<>();

        @SubscribeEvent(AvrixEvents.COMMAND_EXECUTE)
        void onExecute(CommandContext context, String path) {
            paths.add(path);
        }
    }
}
