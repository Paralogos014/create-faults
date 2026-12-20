package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import dev.createfaults.integration.MachineItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CraftingMenu.class)
public abstract class CraftingMenuWearMixin {
    @WrapOperation(method="slotChangedCraftingGrid",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/crafting/CraftingRecipe;assemble(Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack faults$inherit(CraftingRecipe recipe,RecipeInput input,HolderLookup.Provider lookup,Operation<ItemStack> original) {
        return MachineItems.craft(original.call(recipe,input,lookup),input);
    }
}
