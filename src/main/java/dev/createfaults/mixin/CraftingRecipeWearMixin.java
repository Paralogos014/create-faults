package dev.createfaults.mixin;
import dev.createfaults.integration.MachineItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({ShapedRecipe.class,ShapelessRecipe.class})
public abstract class CraftingRecipeWearMixin {
    @Inject(method="matches(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/world/level/Level;)Z", at=@At("RETURN"), cancellable=true)
    private void faults$homogeneous(CraftingInput input, net.minecraft.world.level.Level level, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && input.ingredientCount() == 9
            && dev.createfaults.precision.BatchPacking.conflicts(((CraftingRecipe)(Object)this).getResultItem(level.registryAccess()),
                MachineItems.inputs(input))) cir.setReturnValue(false);
    }
    @Inject(method="assemble(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;",at=@At("RETURN"),cancellable=true)
    private void faults$inherit(CraftingInput input,HolderLookup.Provider lookup,CallbackInfoReturnable<ItemStack> cir) {
        cir.setReturnValue(MachineItems.craft(cir.getReturnValue(),input));
    }
}
