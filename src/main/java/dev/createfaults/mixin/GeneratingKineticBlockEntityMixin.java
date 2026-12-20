package dev.createfaults.mixin;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import dev.createfaults.api.FaultApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GeneratingKineticBlockEntity.class, remap = false)
public abstract class GeneratingKineticBlockEntityMixin {
    @Inject(method = "updateGeneratedRotation", at = @At("HEAD"), cancellable = true)
    private void createFaults$stopRestart(CallbackInfo ci) {
        if (FaultApi.blocked((GeneratingKineticBlockEntity) (Object) this)) ci.cancel();
    }
}
