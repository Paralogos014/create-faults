package dev.createfaults.persistencetest.mixin;

import dev.createfaults.integration.PlayerSaveBuffer;
import dev.createfaults.persistencetest.LoadAcceptance;
import dev.createfaults.persistencetest.PlayerRecovery;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.io.OutputStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PlayerSaveBuffer.class, remap = false)
public abstract class BufferedWriteProbeMixin {
    @Inject(method = "write", at = @At("RETURN"))
    private static void faults$count(java.nio.file.Path file, PlayerSaveBuffer.Encoder encoder, boolean create, CallbackInfo ci) {
        if ("load_test".equals(System.getProperty("faults.persistencePhase"))) {
            LoadAcceptance.bufferedWrites++;
            if (create) LoadAcceptance.exclusiveWrites++;
        }
        if (PlayerRecovery.armed) PlayerRecovery.afterClose();
    }

    @WrapOperation(method = "write", at = @At(value = "INVOKE",
        target = "Ldev/createfaults/integration/PlayerSaveBuffer;encode(Ljava/io/OutputStream;Ldev/createfaults/integration/PlayerSaveBuffer$Encoder;)V"))
    private static void faults$interrupt(OutputStream stream, PlayerSaveBuffer.Encoder encoder, Operation<Void> original) {
        original.call(PlayerRecovery.armed ? PlayerRecovery.interruptible(stream) : stream, encoder);
    }
}
