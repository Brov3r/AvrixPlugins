package com.avrix.api.mixins.server;

import com.avrix.api.database.DatabaseRuntime;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.ServerSavePhaseEvent;
import com.avrix.api.events.ServerSavePhaseEvent.Phase;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.network.GameServer;
import zombie.network.ServerMap;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Mixin for {@link ServerMap} that publishes server stopping and save phase notifications,
 * and starts a bounded best-effort {@link DatabaseRuntime} drain before the native final save.
 * The drain is not a guarantee: it only gives plugin writers the remaining time inside the
 * native save window. The server loop announces a queued stop before JVM shutdown begins.
 * If shutdown bypasses that branch, the native shutdown hook can announce it before the final
 * save instead.
 */
@Mixin(ServerMap.class)
public abstract class ServerMapLifecycleMixin {
    @Unique
    private final AtomicBoolean avrixStopping = new AtomicBoolean();

    @Inject(
            method = "preupdate()V",
            at = @At(value = "INVOKE", target = "Ljava/lang/System;exit(I)V"),
            require = 1,
            allow = 1
    )
    private void avrixBeforeQueuedExit(CallbackInfo callback) {
        if (GameServer.server && !GameServer.softReset && GameServer.udpEngine != null) {
            avrixPublishStopping();
        }
    }

    @Inject(method = "QueuedQuit()V", at = @At("HEAD"), require = 1, allow = 1)
    private void avrixBeforeFinalSave(CallbackInfo callback) {
        if (GameServer.server && !GameServer.softReset && GameServer.udpEngine != null) {
            avrixPublishStopping();
        }
        // Start a bounded best-effort drain before the game begins its final save.
        if (GameServer.server && !GameServer.softReset) {
            DatabaseRuntime.beginServerStop();
        }
    }

    @Unique
    void avrixPublishStopping() {
        // The JVM shutdown hook must not wait on a callback running on the server thread.
        if (avrixStopping.compareAndSet(false, true) && EventManager.hasListeners(AvrixEvents.SERVER_STOPPING)) {
            EventManager.publish(AvrixEvents.SERVER_STOPPING);
        }
    }

    @WrapMethod(method = "QueuedSaveAll(Z)V", require = 1, allow = 1)
    void avrixObserveSave(boolean shutdown, Operation<Void> original) {
        if (!EventManager.hasListeners(AvrixEvents.SERVER_SAVE_PHASE)) {
            original.call(shutdown);
            return;
        }

        EventManager.publish(AvrixEvents.SERVER_SAVE_PHASE, new ServerSavePhaseEvent(Phase.STARTED, shutdown, 0));
        long startedAt = System.nanoTime();
        original.call(shutdown);
        long elapsedNanos = System.nanoTime() - startedAt;
        if (EventManager.hasListeners(AvrixEvents.SERVER_SAVE_PHASE)) {
            EventManager.publish(AvrixEvents.SERVER_SAVE_PHASE,
                    new ServerSavePhaseEvent(Phase.RETURNED, shutdown, elapsedNanos));
        }
    }
}
