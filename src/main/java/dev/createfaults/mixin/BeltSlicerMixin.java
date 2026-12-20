package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.belt.BeltSlicer;
import dev.createfaults.integration.BeltWear;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import java.util.ArrayDeque;
import java.util.HashSet;

@Mixin(BeltSlicer.class)
public abstract class BeltSlicerMixin {
    @Unique private static final ThreadLocal<ArrayDeque<CompoundTag[]>> createFaults$operations = ThreadLocal.withInitial(ArrayDeque::new);
    @WrapMethod(method = {"useWrench", "useConnector"}, remap = false)
    private static ItemInteractionResult createFaults$reshape(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit, BeltSlicer.Feedback feedback, Operation<ItemInteractionResult> original) {
        if (level.isClientSide) return original.call(state, level, pos, player, hand, hit, feedback);
        var before = BeltWear.chain(level, pos, state);
        var candidates = new HashSet<>(before.keySet());
        for (var old : before.keySet()) for (Direction direction : Direction.values()) candidates.add(old.relative(direction));
        CompoundTag[] weakest = {BeltWear.weakest(level, pos)};
        for (var candidate : candidates) if (AllBlocks.BELT.has(level.getBlockState(candidate)))
            weakest[0] = BeltWear.weaker(weakest[0], BeltWear.weakest(level, candidate));
        createFaults$operations.get().push(weakest);
        try {
            var result = original.call(state, level, pos, player, hand, hit, feedback);
            if (result == ItemInteractionResult.SUCCESS) {
                var affected = new HashSet<BlockPos>();
                for (var candidate : candidates) affected.addAll(BeltWear.chain(level, candidate, level.getBlockState(candidate)).keySet());
                for (var location : affected) weakest[0] = BeltWear.weaker(weakest[0], BeltWear.snapshot(level, location));
                for (var location : affected) BeltWear.restore(level, location, weakest[0]);
            }
            return result;
        } finally {
            createFaults$operations.get().pop();
            if (createFaults$operations.get().isEmpty()) createFaults$operations.remove();
        }
    }
    @WrapOperation(method = {"useWrench", "useConnector"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;placeItemBackInInventory(Lnet/minecraft/world/item/ItemStack;)V"), remap = false)
    private static void createFaults$returnParts(Inventory inventory, ItemStack stack, Operation<Void> original) {
        if (!createFaults$operations.get().isEmpty() && (AllItems.BELT_CONNECTOR.isIn(stack) || AllBlocks.SHAFT.isIn(stack))) {
            var data = new CompoundTag();
            data.putString("id", AllItems.BELT_CONNECTOR.isIn(stack) ? "create:belt" : "create:bracketed_kinetic");
            data.put(FaultBehaviour.KEY, createFaults$operations.get().peek()[0].copy());
            stack.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(data));
        }
        original.call(inventory, stack);
    }
    @WrapOperation(method = "useWrench", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"), remap = false)
    private static void createFaults$consumeParts(ItemStack stack, int amount, Operation<Void> original) {
        if (!createFaults$operations.get().isEmpty()) {
            var current = createFaults$operations.get().peek();
            current[0] = BeltWear.weaker(current[0], FaultBehaviour.savedSnapshot(stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag()));
        }
        original.call(stack, amount);
    }
}
