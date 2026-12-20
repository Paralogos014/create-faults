package dev.createfaults.mixin;

import com.simibubi.create.content.kinetics.RotationPropagator;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.api.FaultApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RotationPropagator.class, remap = false)
public abstract class RotationPropagatorMixin {
    @Inject(method = "isConnected", at = @At("HEAD"), cancellable = true)
    private static void createFaults$disconnect(KineticBlockEntity from, KineticBlockEntity to, CallbackInfoReturnable<Boolean> cir) {
        if (FaultApi.blocked(from) || FaultApi.blocked(to)) cir.setReturnValue(false);
    }
    @Inject(method = "getConveyedSpeed", at = @At("HEAD"), cancellable = true)
    private static void createFaults$stopTransmission(KineticBlockEntity from, KineticBlockEntity to, CallbackInfoReturnable<Float> cir) {
        if (FaultApi.blocked(from) || FaultApi.blocked(to)) cir.setReturnValue(0f);
    }
}
