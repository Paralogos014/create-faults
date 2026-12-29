package dev.createfaults.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.createfaults.precision.HarvestPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** Sable already saves NeoForge attachments per plot chunk. Transfer on the actual move loop. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper", remap = false)
public abstract class SablePurityMixin {
    @WrapOperation(method = "moveBlocks", at = @At(value = "INVOKE", target =
        "Ldev/ryanhcode/sable/util/LevelAccelerator;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private static BlockState faults$capture(@Coerce Object accelerator, BlockPos pos, Operation<BlockState> original,
                                              @Local(argsOnly = true) ServerLevel source,
                                              @Share("materialGrade") LocalRef<HarvestPurity.Mark> grade) {
        BlockState state = original.call(accelerator, pos);
        grade.set(HarvestPurity.capture(source, pos, state));
        return state;
    }

    @WrapOperation(method = "moveBlocks", at = @At(value = "INVOKE", ordinal = 0, target =
        "Lnet/minecraft/world/level/chunk/LevelChunk;setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;"))
    private static BlockState faults$restore(LevelChunk destination, BlockPos pos, BlockState state, boolean moved,
                                             Operation<BlockState> original, @Share("materialGrade") LocalRef<HarvestPurity.Mark> grade) {
        BlockState previous = original.call(destination, pos, state, moved);
        if (grade.get() != null) HarvestPurity.restore(destination, pos, state, grade.get());
        return previous;
    }
}
