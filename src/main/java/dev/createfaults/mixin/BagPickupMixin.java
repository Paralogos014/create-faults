package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.bag.Bags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemEntity.class)
public abstract class BagPickupMixin {
    // Keep vanilla pickup checks, NeoForge vetoes, statistics and Post(original, remainder) intact.
    @WrapOperation(method = "playerTouch", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean createFaults$bagPickup(Inventory inventory, ItemStack stack, Operation<Boolean> original) {
        int taken = Bags.pickup(inventory, stack);
        return stack.isEmpty() || original.call(inventory, stack) || taken > 0;
    }
}
