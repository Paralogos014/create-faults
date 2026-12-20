package dev.createfaults.mixin;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SmartBlockEntity.class, remap = false)
public abstract class SmartBlockEntityMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void createFaults$attach(CallbackInfo ci) {
        SmartBlockEntity self = (SmartBlockEntity) (Object) this;
        // Constructor only installs storage; no subclass fields or world access until the first tick.
        self.attachBehaviourLate(new FaultBehaviour(self));
    }
}
