package dev.createfaults.persistencetest.mixin;

import dev.createfaults.precision.OreVeins;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Test-only control group. Keep worldgen and every machine active, suppress only recording ore samples. */
@Mixin(value = OreVeins.class, remap = false)
public abstract class VeinControlMixin {
    @Inject(method = "mark", at = @At("HEAD"), cancellable = true)
    private static void control(WorldGenLevel level, BlockPos pos, BlockState state, OreVeins cursor,
                                CallbackInfoReturnable<OreVeins> cir) {
        cir.setReturnValue(cursor);
    }
}
