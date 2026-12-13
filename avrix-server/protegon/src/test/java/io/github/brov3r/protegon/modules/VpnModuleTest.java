package io.github.brov3r.protegon.modules;

import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.scheduler.SchedulerRuntime;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that VPN work crosses from a worker thread to the game thread through the
 * scheduler and is dropped when the module is disabled.
 */
class VpnModuleTest {

    @Test
    void aQueuedActionRunsOnlyOnTheNextGameTick() {
        VpnModule module = new VpnModule();
        module.onEnable();
        try {
            AtomicReference<Thread> executionThread = new AtomicReference<>();
            CompletableFuture.runAsync(
                    () -> module.runOnGameThread(() -> executionThread.set(Thread.currentThread())))
                    .join();

            assertThat(executionThread.get())
                    .as("work submitted from a worker thread must wait for a game tick")
                    .isNull();

            SchedulerRuntime.gameTick();

            assertThat(executionThread.get())
                    .as("the queued action must run on the thread that drives the game tick")
                    .isSameAs(Thread.currentThread());
        } finally {
            module.onDisable();
        }
    }

    @Test
    void disablingTheModuleDropsQueuedAndLaterActions() {
        VpnModule module = new VpnModule();
        module.onEnable();
        AtomicInteger executions = new AtomicInteger();
        try {
            CompletableFuture.runAsync(
                    () -> module.runOnGameThread(executions::incrementAndGet))
                    .join();

            module.onDisable();

            CompletableFuture.runAsync(
                    () -> module.runOnGameThread(executions::incrementAndGet))
                    .join();

            assertThat(Scheduler.get().cancelAll(module))
                    .as("disabling the module must cancel every queued task")
                    .isZero();

            SchedulerRuntime.gameTick();

            assertThat(executions)
                    .as("neither the queued nor the rejected action may run")
                    .hasValue(0);
        } finally {
            module.onDisable();
        }
    }
}
