package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.backup.SaveFence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.GameTime;
import zombie.network.ServerChunkLoader;

/**
 * Mixin for {@code zombie.network.ServerChunkLoader$SaveGameTimeTask} that tracks when the save of
 * the world clock is queued and when it is written.
 * <p>
 * The constructor hook assigns a sequence number after the task has captured the serialized game
 * time, so the number is already available when the task is put into the save queue. The save hook
 * publishes that sequence once {@code save()} returns, which happens after the game time file has
 * been written. Tasks are processed by the chunk save thread in queue order, so publishing the last
 * sequence at capture time also proves that every earlier chunk save is on disk. The sequence lives
 * in a mixin-unique field, so the target class is not changed in any other way.
 */
@Mixin(targets = "zombie.network.ServerChunkLoader$SaveGameTimeTask", remap = false)
public class TimeSaveMixin {

    /**
     * Sequence of the queued save task, assigned by {@link SaveFence}.
     */
    @Unique
    private long survivexSaveSequence;

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private TimeSaveMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Registers the task in the save fence as soon as it has been constructed for the queue.
     *
     * @param loader   chunk loader that owns the task, unused by the fence
     * @param gameTime game time captured by the task, unused by the fence
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "<init>", at = @At("RETURN"), require = 1, allow = 1)
    private void survivex$recordQueuedSave(
            ServerChunkLoader loader, GameTime gameTime, CallbackInfo callback
    ) {
        this.survivexSaveSequence = SaveFence.onSaveTaskQueued();
    }

    /**
     * Publishes the task as written after its save method returns.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "save()V", at = @At("RETURN"), require = 1, allow = 1)
    private void survivex$publishCompletedSave(CallbackInfo callback) {
        SaveFence.onSaveTaskCompleted(this.survivexSaveSequence);
    }
}
