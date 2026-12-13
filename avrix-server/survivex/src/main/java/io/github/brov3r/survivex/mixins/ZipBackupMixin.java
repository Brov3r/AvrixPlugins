package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.backup.BackupCoordinator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.backup.ZipBackup;

/**
 * Mixin for {@link ZipBackup} that substitutes a requested SurviveX backup for the periodic one.
 * <p>
 * The hook runs at the head of {@code onPeriod()}. When a requested job is ready and no vanilla
 * backup is running, the job owns the vanilla {@code backupThread} field, so periodic backups,
 * queued world saves and {@code waitFinish()} observe the worker exactly like a vanilla backup.
 * The worker captures the world with the vanilla {@code writeBackupFile} method and publishes it
 * through the SurviveX backup store. Vanilla periodic backups continue unchanged otherwise.
 */
@Mixin(ZipBackup.class)
public class ZipBackupMixin {

    @Shadow
    private static Thread backupThread;

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ZipBackupMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Starts a requested backup worker and suppresses the vanilla periodic backup for this tick.
     *
     * @param callback injection callback used to cancel the vanilla periodic backup
     */
    @Inject(
            method = "onPeriod()V",
            at = @At("HEAD"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private static void survivex$startRequestedBackup(CallbackInfo callback) {
        BackupCoordinator.Claim claim = BackupCoordinator.claim(
                (serverName, backupDirectory) -> writeBackupFile(serverName, backupDirectory));
        if (claim == null) {
            return;
        }

        backupThread = claim.thread();
        try {
            backupThread.start();
        } catch (RuntimeException ex) {
            backupThread = null;
            BackupCoordinator.startFailed(claim, ex);
            return;
        }
        callback.cancel();
    }

    @Shadow
    private static boolean writeBackupFile(String serverName, String backupDirectory) {
        throw new AssertionError("Shadow method");
    }
}
