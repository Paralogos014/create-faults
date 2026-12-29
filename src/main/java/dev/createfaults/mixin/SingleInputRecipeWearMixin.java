package dev.createfaults.mixin;
import dev.createfaults.integration.MachineItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({SingleItemRecipe.class,AbstractCookingRecipe.class})
public abstract class SingleInputRecipeWearMixin {
    @Inject(method="assemble(Lnet/minecraft/world/item/crafting/SingleRecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;",at=@At("RETURN"),cancellable=true)
    private void faults$inherit(SingleRecipeInput input,HolderLookup.Provider lookup,CallbackInfoReturnable<ItemStack> cir) {
        var result = MachineItems.craft(cir.getReturnValue(),input);
        cir.setReturnValue((Object)this instanceof SmeltingRecipe || (Object)this instanceof BlastingRecipe
            ? dev.createfaults.precision.Metallurgy.smelt(input.item(), result, 0) : result);
    }
}
