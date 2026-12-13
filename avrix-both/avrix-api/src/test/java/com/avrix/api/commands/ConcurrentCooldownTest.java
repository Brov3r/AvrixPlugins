package com.avrix.api.commands;

import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ConcurrentCooldownTest {

    private static final String COMMAND_NAME = "fanoutcooldown";
    private static final String COMMAND_PATH = "/" + COMMAND_NAME;
    private static final String EXECUTED = "executed";
    private static final int TIMERS = 300;
    private static final int RESETTERS = 8;
    private static final long TIMEOUT_SECONDS = 60;

    @Test
    void removesEveryPrimedTimerExactlyOnceUnderConcurrentResets() throws Exception {
        Object owner = new Object();
        CountDownLatch ready = new CountDownLatch(RESETTERS);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService resetters = Executors.newFixedThreadPool(RESETTERS);
        try {
            CommandManager.register(owner, new FanoutCooldownCommand());
            IsoPlayer player = mock(IsoPlayer.class);
            for (int index = 0; index < TIMERS; index++) {
                assertThat(CommandManager.dispatchCommand(COMMAND_PATH, playerSource(index, player)))
                        .isEqualTo(EXECUTED);
            }

            List<Future<Integer>> pending = new ArrayList<>(RESETTERS);
            for (int worker = 0; worker < RESETTERS; worker++) {
                int first = worker;
                pending.add(resetters.submit(() -> {
                    ready.countDown();
                    if (!start.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent reset latch timed out");
                    }
                    int removed = 0;
                    for (int index = first; index < TIMERS; index += RESETTERS) {
                        removed += CommandManager.resetCooldown(COMMAND_PATH, username(index));
                    }
                    return removed;
                }));
            }

            assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int removed = CommandManager.resetCooldown(COMMAND_PATH);
            for (Future<Integer> future : pending) {
                removed += future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }

            assertThat(removed).isEqualTo(TIMERS);
            assertThat(CommandManager.resetCooldown(COMMAND_PATH)).isZero();
        } finally {
            start.countDown();
            resetters.shutdownNow();
            CommandManager.unregisterAll(owner);
        }
    }

    private static CommandSource playerSource(int index, IsoPlayer player) {
        return new CommandSource(CommandSource.Type.PLAYER, username(index), player, null, "concurrent");
    }

    private static String username(int index) {
        return "CooldownPlayer" + index;
    }

    @CommandInfo(
            name = COMMAND_NAME,
            cooldown = 1,
            cooldownUnit = TimeUnit.HOURS,
            scope = CommandScope.BOTH
    )
    private static final class FanoutCooldownCommand implements Command {

        @Override
        public String execute(CommandContext context) {
            return EXECUTED;
        }
    }
}
