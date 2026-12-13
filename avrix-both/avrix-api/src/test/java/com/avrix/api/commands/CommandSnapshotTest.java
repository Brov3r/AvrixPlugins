package com.avrix.api.commands;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that command snapshots stay internally consistent while a command is re-registered.
 */
class CommandSnapshotTest {

    private static final String PRIMARY_NAME = "snapshotsample";
    private static final String FIRST_ALIAS = "snapshotsampleone";
    private static final String SECOND_ALIAS = "snapshotsampletwo";
    private static final String PREFIX = "!";
    private static final String PRIMARY_KEY = PREFIX + PRIMARY_NAME;
    private static final String FIRST_ALIAS_KEY = PREFIX + FIRST_ALIAS;
    private static final String SECOND_ALIAS_KEY = PREFIX + SECOND_ALIAS;
    private static final String MUTATION_KEY = PRIMARY_KEY + "-mutation";
    private static final String RESULT = "snapshot";

    private static final int READERS = 2;
    // An odd count leaves the second instance registered, so a retained snapshot must not follow it.
    private static final int REGISTRATIONS = 301;
    private static final int MAX_READS = 20_000;
    private static final long TIMEOUT_SECONDS = 60;

    @Test
    void keepsEveryReadSnapshotConsistentWhileTheSameCommandIsReRegistered() throws Exception {
        Object owner = new Object();
        Command first = new SnapshotCommand();
        Command second = new SnapshotCommand();
        CommandMetadata firstMetadata = metadata(FIRST_ALIAS);
        CommandMetadata secondMetadata = metadata(SECOND_ALIAS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch readersReady = new CountDownLatch(READERS);
        CountDownLatch writerDone = new CountDownLatch(1);
        ExecutorService readers = Executors.newFixedThreadPool(READERS);

        try {
            CommandManager.register(owner, first, firstMetadata);
            Map<String, Command> retained = CommandManager.getCommands();
            assertSnapshot(retained, first, second);

            List<Future<?>> pending = new ArrayList<>(READERS);
            for (int reader = 0; reader < READERS; reader++) {
                pending.add(readers.submit(() -> {
                    await(start);
                    assertSnapshot(CommandManager.getCommands(), first, second);
                    readersReady.countDown();
                    int reads = 0;
                    while (writerDone.getCount() != 0 && reads < MAX_READS) {
                        assertSnapshot(CommandManager.getCommands(), first, second);
                        reads++;
                    }
                    assertSnapshot(CommandManager.getCommands(), first, second);
                    return null;
                }));
            }

            start.countDown();
            assertThat(readersReady.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            for (int index = 0; index < REGISTRATIONS; index++) {
                boolean useSecond = index % 2 == 0;
                CommandManager.register(
                        owner,
                        useSecond ? second : first,
                        useSecond ? secondMetadata : firstMetadata
                );
            }
            writerDone.countDown();

            for (Future<?> future : pending) {
                future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }

            assertThat(CommandManager.getCommands().get(PRIMARY_KEY)).isSameAs(second);
            assertSnapshot(CommandManager.getCommands(), first, second);
            assertThat(retained.get(PRIMARY_KEY)).isSameAs(first);
            assertSnapshot(retained, first, second);
        } finally {
            writerDone.countDown();
            start.countDown();
            readers.shutdownNow();
            CommandManager.unregisterAll(owner);
        }
    }

    private static CommandMetadata metadata(String alias) {
        return CommandMetadata.builder()
                .name(PRIMARY_NAME)
                .prefix(PREFIX)
                .aliases(alias)
                .build();
    }

    private static void assertSnapshot(Map<String, Command> snapshot, Command first, Command second) {
        Command canonical = snapshot.get(PRIMARY_KEY);
        assertThat(canonical).as("canonical command").isNotNull();

        if (canonical == first) {
            assertThat(snapshot.get(FIRST_ALIAS_KEY)).as("alias of the first instance").isSameAs(first);
            assertThat(snapshot.containsKey(SECOND_ALIAS_KEY)).as("stale second alias").isFalse();
        } else if (canonical == second) {
            assertThat(snapshot.get(SECOND_ALIAS_KEY)).as("alias of the second instance").isSameAs(second);
            assertThat(snapshot.containsKey(FIRST_ALIAS_KEY)).as("stale first alias").isFalse();
        } else {
            throw new AssertionError("Snapshot exposes an unexpected command instance");
        }

        assertImmutable(snapshot, canonical);
    }

    private static void assertImmutable(Map<String, Command> snapshot, Command command) {
        try {
            snapshot.put(MUTATION_KEY, command);
            throw new AssertionError("Command snapshot must reject mutation");
        } catch (UnsupportedOperationException expected) {
            // Read-only snapshots must throw before changing the map.
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Command snapshot latch timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the command snapshot latch", exception);
        }
    }

    private static final class SnapshotCommand implements Command {

        @Override
        public String execute(CommandContext context) {
            return RESULT;
        }
    }
}
