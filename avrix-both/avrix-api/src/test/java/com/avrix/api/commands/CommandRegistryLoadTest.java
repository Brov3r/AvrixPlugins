package com.avrix.api.commands;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CommandRegistryLoadTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandRegistryLoadTest.class);

    private static final int COMMANDS = 1_000;
    private static final int OWNERS = 20;
    private static final int COMMANDS_PER_OWNER = COMMANDS / OWNERS;
    private static final int LOOKUPS = 20_000;
    private static final int DISPATCHES = 500;
    private static final int DESCRIPTOR_LOOKUPS = 2_000;
    private static final int PAIRED_LIST_CALLS = 100;
    private static final long NANOS_PER_MICRO = 1_000L;

    @Test
    void registersAndServesFullCommandRegistry() {
        String[] names = new String[COMMANDS];
        String[] aliases = new String[COMMANDS];
        String[] prefixedAliases = new String[COMMANDS];
        for (int index = 0; index < COMMANDS; index++) {
            names[index] = "loadcmd" + index;
            aliases[index] = "loadalias" + index;
            prefixedAliases[index] = "!" + aliases[index];
        }

        Object[] owners = new Object[OWNERS];
        for (int index = 0; index < OWNERS; index++) {
            owners[index] = new Object();
        }

        Set<String> preexisting = Set.copyOf(CommandManager.getCommands().keySet());
        long registerUs = 0L;
        long lookupUs = 0L;
        long dispatchUs = 0L;
        long descriptorUs = 0L;
        long listsUs = 0L;
        long unregisterUs = 0L;
        int remaining = -1;
        Map<String, Command> primarySnapshot = Map.of();
        Map<String, Command> commandsSnapshot = Map.of();

        try {
            boolean firstAliasPublished = false;
            long registerStart = System.nanoTime();
            for (int index = 0; index < COMMANDS; index++) {
                String name = names[index];
                CommandMetadata metadata = CommandMetadata.builder()
                        .name(name)
                        .prefix("!")
                        .aliases(aliases[index])
                        .description("load command")
                        .usage("!" + name)
                        .build();
                CommandManager.register(owners[index / COMMANDS_PER_OWNER], context -> name, metadata);
            }
            firstAliasPublished = CommandManager.isCommandRegistered(prefixedAliases[0]);
            registerUs = elapsedMicros(registerStart);

            assertThat(firstAliasPublished).isTrue();
            assertThat(CommandManager.getPrimaryCommands().size()).isGreaterThanOrEqualTo(COMMANDS);
            assertThat(CommandManager.getCommands().keySet()).containsAll(preexisting);

            int lookupsMatched = 0;
            long lookupStart = System.nanoTime();
            for (int index = 0; index < LOOKUPS; index++) {
                if (CommandManager.isCommandRegistered(prefixedAliases[index % COMMANDS])) {
                    lookupsMatched++;
                }
            }
            lookupUs = elapsedMicros(lookupStart);
            assertThat(lookupsMatched).isEqualTo(LOOKUPS);

            CommandSource source = new CommandSource(
                    CommandSource.Type.PLAYER, "LoadTester", mock(IsoPlayer.class), null, "127.0.0.1");
            int dispatchesMatched = 0;
            long dispatchStart = System.nanoTime();
            for (int index = 0; index < DISPATCHES; index++) {
                int slot = index % COMMANDS;
                if (names[slot].equals(CommandManager.dispatchCommand(prefixedAliases[slot], source))) {
                    dispatchesMatched++;
                }
            }
            dispatchUs = elapsedMicros(dispatchStart);
            assertThat(dispatchesMatched).isEqualTo(DISPATCHES);

            int descriptorsMatched = 0;
            long descriptorStart = System.nanoTime();
            for (int index = 0; index < DESCRIPTOR_LOOKUPS; index++) {
                int slot = index % COMMANDS;
                CommandDescriptor descriptor = CommandManager.getDescriptor(aliases[slot]);
                if (descriptor != null && "!".equals(descriptor.prefix())
                        && names[slot].equals(descriptor.name())) {
                    descriptorsMatched++;
                }
            }
            descriptorUs = elapsedMicros(descriptorStart);
            assertThat(descriptorsMatched).isEqualTo(DESCRIPTOR_LOOKUPS);

            long primaryEntries = 0L;
            long allEntries = 0L;
            long listsStart = System.nanoTime();
            for (int index = 0; index < PAIRED_LIST_CALLS; index++) {
                primaryEntries += CommandManager.getPrimaryCommands().size();
                allEntries += CommandManager.getCommands().size();
            }
            listsUs = elapsedMicros(listsStart);
            assertThat(primaryEntries).isGreaterThanOrEqualTo((long) COMMANDS * PAIRED_LIST_CALLS);
            assertThat(allEntries).isGreaterThanOrEqualTo((long) COMMANDS * 2 * PAIRED_LIST_CALLS);

            primarySnapshot = CommandManager.getPrimaryCommands();
            commandsSnapshot = CommandManager.getCommands();
        } finally {
            long unregisterStart = System.nanoTime();
            for (Object owner : owners) {
                CommandManager.unregisterAll(owner);
            }

            int stillRegistered = 0;
            for (String prefixedAlias : prefixedAliases) {
                if (CommandManager.isCommandRegistered(prefixedAlias)) {
                    stillRegistered++;
                }
            }
            remaining = stillRegistered;
            unregisterUs = elapsedMicros(unregisterStart);
        }

        LOGGER.info("COMMAND_LOAD commands={} registerUs={} lookup20kUs={} dispatch500Us={} "
                        + "descriptor2kUs={} lists100Us={} unregisterUs={}",
                COMMANDS, registerUs, lookupUs, dispatchUs, descriptorUs, listsUs, unregisterUs);

        assertThat(remaining).isZero();
        assertThat(CommandManager.getCommands().keySet()).containsAll(preexisting);
        assertThat(primarySnapshot).containsKey("!" + names[0]);
        assertThat(commandsSnapshot).containsKeys("!" + names[0], prefixedAliases[0]);
    }

    private static long elapsedMicros(long startNanos) {
        return (System.nanoTime() - startNanos) / NANOS_PER_MICRO;
    }
}
