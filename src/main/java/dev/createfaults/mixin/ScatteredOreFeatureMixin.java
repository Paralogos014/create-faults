package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.createfaults.precision.OreVeins;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.ScatteredOreFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ScatteredOreFeature.class)
public abstract class ScatteredOreFeatureMixin {
    @ModifyExpressionValue(method = "place", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/WorldGenLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean faults$recordVein(boolean placed, @Local WorldGenLevel world,
                                       @Local BlockPos.MutableBlockPos pos, @Local OreConfiguration.TargetBlockState target,
                                       @Share("vein") LocalRef<OreVeins> vein) {
        if (placed) vein.set(OreVeins.mark(world, pos, target.state, vein.get()));
        return placed;
    }
}
