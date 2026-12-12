package com.avrix.api.mixins.server;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.ServerSavePhaseEvent;
import com.avrix.api.events.ServerSavePhaseEvent.Phase;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Server lifecycle event contracts")
class ServerLifecycleEventsTest {
    private final ServerMapLifecycleMixin lifecycle = new ServerMapLifecycleMixin() { };

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("Save events surround the native call and preserve the shutdown flag")
    void publishesSavePhasesOnNormalReturn(boolean shutdown) {
        SaveListener listener = new SaveListener();
        EventManager.register(listener);
        try {
            lifecycle.avrixObserveSave(shutdown, args -> {
                assertThat(args).containsExactly(shutdown);
                assertThat(listener.phases).containsExactly(new ServerSavePhaseEvent(Phase.STARTED, shutdown, 0));
                return null;
            });
        } finally {
            EventManager.unregister(listener);
        }

        assertThat(listener.phases).hasSize(2);
        ServerSavePhaseEvent returned = listener.phases.get(1);
        assertThat(returned.phase()).isEqualTo(Phase.RETURNED);
        assertThat(returned.shutdown()).isEqualTo(shutdown);
        assertThat(returned.elapsedNanos()).isNotNegative();
    }

    @Test
    @DisplayName("An escaping save error propagates without a returned event")
    void doesNotPublishReturnedWhenSaveThrows() {
        SaveListener listener = new SaveListener();
        IllegalStateException failure = new IllegalStateException("Save failed");
        EventManager.register(listener);
        try {
            assertThatThrownBy(() -> lifecycle.avrixObserveSave(false, args -> {
                throw failure;
            })).isSameAs(failure);
        } finally {
            EventManager.unregister(listener);
        }

        assertThat(listener.phases).containsExactly(new ServerSavePhaseEvent(Phase.STARTED, false, 0));
    }

    @Test
    @DisplayName("A concurrent shutdown fallback neither repeats nor waits for the server loop notification")
    void doesNotPublishStoppingTwiceOrBlockTheFallback() throws Exception {
        CountDownLatch listenerEntered = new CountDownLatch(1);
        CountDownLatch finishListener = new CountDownLatch(1);
        AtomicInteger notifications = new AtomicInteger();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.SERVER_STOPPING)
            private void onStopping() throws InterruptedException {
                notifications.incrementAndGet();
                listenerEntered.countDown();
                finishListener.await();
            }
        };

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            EventManager.register(listener);
            try {
                Future<?> serverLoop = executor.submit(lifecycle::avrixPublishStopping);
                assertThat(listenerEntered.await(5, TimeUnit.SECONDS)).isTrue();

                executor.submit(lifecycle::avrixPublishStopping).get(5, TimeUnit.SECONDS);
                assertThat(notifications.get()).isEqualTo(1);

                finishListener.countDown();
                serverLoop.get(5, TimeUnit.SECONDS);
            } finally {
                finishListener.countDown();
                EventManager.unregister(listener);
            }
        }
    }

    @Test
    @DisplayName("A reload notification exposes no command response and leaves the return value unchanged")
    void publishesReloadWithoutPassingTheCommandResponse() {
        ReloadOptionsCommandMixin reload = new ReloadOptionsCommandMixin() { };
        CallbackInfoReturnable<String> callback = new CallbackInfoReturnable<>("Command", false, "Options reloaded");
        List<Object> received = new ArrayList<>();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.SERVER_OPTIONS_RELOADED)
            private void onOptionsReloaded(Object argument) {
                received.add(argument);
            }
        };

        EventManager.register(listener);
        try {
            reload.avrixOnCommandReturned(callback);
        } finally {
            EventManager.unregister(listener);
        }

        assertThat(received).containsExactly((Object) null);
        assertThat(callback.getReturnValue()).isEqualTo("Options reloaded");
        assertThat(callback.isCancelled()).isFalse();
    }

    private static final class SaveListener {
        private final List<ServerSavePhaseEvent> phases = new ArrayList<>();

        @SubscribeEvent(AvrixEvents.SERVER_SAVE_PHASE)
        private void onSavePhase(ServerSavePhaseEvent event) {
            phases.add(event);
        }
    }
}
