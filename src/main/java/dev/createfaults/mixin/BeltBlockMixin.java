package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.belt.BeltBlock;
import dev.createfaults.integration.BeltWear;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BeltBlock.class)
public abstract class BeltBlockMixin {
    @WrapMethod(method = "onRemove")
    private void createFaults$restorePulleyWear(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving, Operation<Void> original) {
        var before = BeltWear.chain(level, pos, state);
        original.call(state, level, pos, replacement, moving);
        if (!moving && state.getBlock() != replacement.getBlock()) before.forEach((where, data) -> {
            if (AllBlocks.SHAFT.has(level.getBlockState(where))) BeltWear.restore(level, where, data);
        });
    }
}
