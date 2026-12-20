package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.simibubi.create.content.kinetics.deployer.DeployerBlockEntity;
import dev.createfaults.precision.ProcessingClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = DeployerBlockEntity.class, remap = false)
public abstract class DeployerClockMixin {
    @ModifyReturnValue(method = "getTimerSpeed", at = @At("RETURN"))
    private int faults$deployerProgress(int amount) {
        return ProcessingClock.progress((DeployerBlockEntity) (Object) this, amount);
    }
}
