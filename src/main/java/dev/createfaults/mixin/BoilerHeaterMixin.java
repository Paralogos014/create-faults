package dev.createfaults.mixin;

import com.simibubi.create.api.boiler.BoilerHeater;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.api.FaultApi;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BoilerHeater.class, remap = false)
public interface BoilerHeaterMixin {
    @Inject(method = "findHeat", at = @At("HEAD"), cancellable = true)
    private static void createFaults$noHeatDuringFault(Level level, BlockPos pos, BlockState state, CallbackInfoReturnable<Float> cir) {
        if (level.getBlockEntity(pos) instanceof SmartBlockEntity machine && FaultApi.blocked(machine))
            cir.setReturnValue((float) BoilerHeater.NO_HEAT);
    }
}
