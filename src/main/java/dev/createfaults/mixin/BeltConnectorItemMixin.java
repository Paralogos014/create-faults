package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.belt.item.BeltConnectorItem;
import dev.createfaults.integration.BeltWear;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import java.util.LinkedHashMap;
import java.util.Map;

@Mixin(BeltConnectorItem.class)
public abstract class BeltConnectorItemMixin {
    @WrapMethod(method = "createBelts", remap = false)
    private static void createFaults$keepShafts(Level level, BlockPos start, BlockPos end, Operation<Void> original) {
        Map<BlockPos, CompoundTag> old = new LinkedHashMap<>();
        BlockPos delta = end.subtract(start);
        int length = Math.max(Math.abs(delta.getX()), Math.max(Math.abs(delta.getY()), Math.abs(delta.getZ())));
        if (length > 0 && length <= 1000 && !level.isClientSide) {
            for (int i = 0; i <= length; i++) {
                BlockPos pos = start.offset(Integer.signum(delta.getX()) * i, Integer.signum(delta.getY()) * i, Integer.signum(delta.getZ()) * i);
                old.put(pos, BeltWear.snapshot(level, pos));
            }
        }
        original.call(level, start, end);
        old.forEach((pos, data) -> { if (AllBlocks.BELT.has(level.getBlockState(pos))) BeltWear.restore(level, pos, data); });
    }

    @WrapOperation(method = "useOn", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/kinetics/belt/item/BeltConnectorItem;createBelts(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)V", remap = false))
    private void createFaults$relay(Level level, BlockPos start, BlockPos end, Operation<Void> original, UseOnContext context) {
        original.call(level, start, end);
        BeltWear.relay(level, start, context.getItemInHand());
    }
}
