package dev.createfaults.mixin;

import com.simibubi.create.content.fluids.spout.SpoutBlockEntity;
import com.simibubi.create.content.kinetics.belt.behaviour.BeltProcessingBehaviour.ProcessingResult;
import dev.createfaults.api.FaultApi;
import dev.createfaults.integration.FaultBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SpoutBlockEntity.class, remap = false)
public abstract class SpoutBlockEntityMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/foundation/blockEntity/SmartBlockEntity;tick()V", shift = At.Shift.AFTER), cancellable = true)
    private void createFaults$workClock(CallbackInfo ci) {
        var behaviour = ((SpoutBlockEntity) (Object) this).getBehaviour(FaultBehaviour.TYPE);
        if (behaviour != null && !behaviour.allowWorkTick()) ci.cancel();
    }
    @Inject(method = "whenItemHeld", at = @At("HEAD"), cancellable = true)
    private void createFaults$holdRecipe(CallbackInfoReturnable<ProcessingResult> cir) {
        var self = (SpoutBlockEntity) (Object) this;
        var behaviour = self.getBehaviour(FaultBehaviour.TYPE);
        if (FaultApi.blocked(self) || (behaviour != null && !behaviour.allowWorkTick())) cir.setReturnValue(ProcessingResult.HOLD);
    }
}
