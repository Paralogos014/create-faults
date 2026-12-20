package dev.createfaults.mixin;

import com.simibubi.create.content.kinetics.steamEngine.PoweredShaftBlockEntity;
import dev.createfaults.api.FaultApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** This generator overrides capacity without calling the generic kinetic implementation. */
@Mixin(value = PoweredShaftBlockEntity.class, remap = false)
public abstract class PoweredShaftBlockEntityMixin extends com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity {
    protected PoweredShaftBlockEntityMixin(net.minecraft.world.level.block.entity.BlockEntityType<?> type,
                                          net.minecraft.core.BlockPos pos,
                                          net.minecraft.world.level.block.state.BlockState state) {
        super(type, pos, state);
    }

    @Inject(method = "calculateAddedStressCapacity", at = @At("RETURN"), cancellable = true)
    private void createFaults$capacity(CallbackInfoReturnable<Float> cir) {
        lastCapacityProvided = (float) (cir.getReturnValueF() * FaultApi.efficiency((PoweredShaftBlockEntity) (Object) this));
        cir.setReturnValue(lastCapacityProvided);
    }
}
