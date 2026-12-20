package dev.createfaults.mixin;
import dev.createfaults.integration.MachineItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SmithingTransformRecipe.class)
public abstract class SmithingRecipeWearMixin {
    @Inject(method="assemble(Lnet/minecraft/world/item/crafting/SmithingRecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;",at=@At("RETURN"),cancellable=true)
    private void faults$inherit(SmithingRecipeInput input,HolderLookup.Provider lookup,CallbackInfoReturnable<ItemStack> cir) {
        cir.setReturnValue(MachineItems.craft(cir.getReturnValue(),input));
    }
}
