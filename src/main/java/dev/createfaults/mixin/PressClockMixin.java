package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.simibubi.create.content.kinetics.press.PressingBehaviour;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.precision.ProcessingClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = PressingBehaviour.class, remap = false)
public abstract class PressClockMixin {
    @ModifyReturnValue(method = "getRunningTickSpeed", at = @At("RETURN"))
    private int faults$pressProgress(int amount) {
        var press = (PressingBehaviour) (Object) this;
        return press.specifics instanceof SmartBlockEntity machine ? ProcessingClock.progress(machine, amount) : amount;
    }
}
