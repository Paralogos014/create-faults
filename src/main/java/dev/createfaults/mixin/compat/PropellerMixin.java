package dev.createfaults.mixin.compat;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.api.FaultApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = {
    "dev.eriksonn.aeronautics.content.blocks.propeller.small.BasePropellerBlockEntity",
    "dev.eriksonn.aeronautics.content.blocks.propeller.bearing.propeller_bearing.PropellerBearingBlockEntity"
}, remap = false)
public abstract class PropellerMixin {
    // Native rotation inertia may remain visible; a broken machine must not produce powered thrust.
    @Inject(method = {"getThrust", "getAirflow"}, at = @At("HEAD"), cancellable = true)
    private void createFaults$stopCachedOutput(CallbackInfoReturnable<Double> cir) {
        if (FaultApi.blocked((SmartBlockEntity) (Object) this)) cir.setReturnValue(0d);
    }
    @Inject(method = "isActive", at = @At("HEAD"), cancellable = true)
    private void createFaults$inactive(CallbackInfoReturnable<Boolean> cir) {
        if (FaultApi.blocked((SmartBlockEntity) (Object) this)) cir.setReturnValue(false);
    }
}
