package dev.createfaults.mixin;

import com.simibubi.create.content.fluids.drain.ItemDrainBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ItemDrainBlockEntity.class, remap = false)
public abstract class ItemDrainBlockEntityMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/foundation/blockEntity/SmartBlockEntity;tick()V", shift = At.Shift.AFTER), cancellable = true)
    private void createFaults$workClock(CallbackInfo ci) {
        var behaviour = ((ItemDrainBlockEntity) (Object) this).getBehaviour(FaultBehaviour.TYPE);
        if (behaviour != null && !behaviour.allowWorkTick()) ci.cancel();
    }
}
