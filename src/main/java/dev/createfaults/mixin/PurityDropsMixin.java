package dev.createfaults.mixin;

import dev.createfaults.precision.HarvestPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class PurityDropsMixin {
    @Inject(method = "getDrops", at = @At("RETURN"))
    private void faults$harvest(LootParams.Builder params, CallbackInfoReturnable<List<ItemStack>> cir) {
        HarvestPurity.drops((BlockState) (Object) this, params, cir.getReturnValue());
    }

    @Inject(method = "onRemove", at = @At("RETURN"))
    private void faults$forget(Level level, BlockPos pos, BlockState next, boolean movedByPiston, CallbackInfo ci) {
        if (level instanceof ServerLevel server) HarvestPurity.removed(server, pos, (BlockState) (Object) this, next);
    }
}
