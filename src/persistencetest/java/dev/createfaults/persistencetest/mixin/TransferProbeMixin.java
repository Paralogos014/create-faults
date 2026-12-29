package dev.createfaults.persistencetest.mixin;

import dev.createfaults.integration.PlayerJournal;
import dev.createfaults.persistencetest.TransferRecovery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Loaded only by verify-transfer-recovery.ps1. There are no halt or kill hooks in the release JAR. */
@Mixin(value = PlayerJournal.class, remap = false)
public abstract class TransferProbeMixin {
    @Inject(method = "writePrefix", at = @At("RETURN"))
    private static void faults$prefix(CallbackInfo ci) throws Exception { TransferRecovery.prefix(); }

    @Inject(method = "commit", at = @At("RETURN"))
    private static void faults$commit(CallbackInfo ci) throws Exception { TransferRecovery.committed(); }

    @Inject(method = "publish", at = @At("RETURN"))
    private static void faults$publish(CallbackInfo ci) throws Exception { TransferRecovery.published(); }
}
