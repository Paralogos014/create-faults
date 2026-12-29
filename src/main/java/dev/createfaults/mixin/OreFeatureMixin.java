package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.createfaults.precision.OreVeins;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(OreFeature.class)
public abstract class OreFeatureMixin {
    @ModifyExpressionValue(method = "doPlace", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState faults$recordVein(BlockState old, @Local(argsOnly = true) WorldGenLevel world,
                                         @Local BlockPos.MutableBlockPos pos, @Local OreConfiguration.TargetBlockState target,
                                         @Share("vein") LocalRef<OreVeins> vein) {
        vein.set(OreVeins.mark(world, pos, target.state, vein.get()));
        return old;
    }
}
