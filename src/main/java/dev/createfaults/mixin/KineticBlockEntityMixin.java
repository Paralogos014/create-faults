package dev.createfaults.mixin;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.api.FaultApi;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

@Mixin(value = KineticBlockEntity.class, remap = false)
public abstract class KineticBlockEntityMixin {
    @Shadow protected float lastCapacityProvided;
    @Inject(method = "getSpeed", at = @At("RETURN"), cancellable = true)
    private void createFaults$effectiveSpeed(CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue((float) (cir.getReturnValueF() * FaultApi.efficiency((KineticBlockEntity) (Object) this)));
    }

    @Inject(method = "calculateAddedStressCapacity", at = @At("RETURN"), cancellable = true)
    private void createFaults$effectiveCapacity(CallbackInfoReturnable<Float> cir) {
        lastCapacityProvided = (float) (cir.getReturnValueF() * FaultApi.efficiency((KineticBlockEntity) (Object) this));
        cir.setReturnValue(lastCapacityProvided);
    }

    @Inject(method = "addToGoggleTooltip", at = @At("RETURN"), cancellable = true)
    private void createFaults$tooltip(List<Component> tooltip, boolean sneaking, CallbackInfoReturnable<Boolean> cir) {
        FaultBehaviour behaviour = ((KineticBlockEntity) (Object) this).getBehaviour(FaultBehaviour.TYPE);
        if (behaviour != null && behaviour.state() != null) {
            behaviour.addTooltip(tooltip);
            cir.setReturnValue(true);
        }
    }
}
