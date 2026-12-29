package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import com.simibubi.create.foundation.recipe.DummyCraftingContainer;
import net.neoforged.neoforge.items.IItemHandler;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.ByproductIngredient;
import dev.createfaults.precision.RoughMixingRecipe;
import net.minecraft.core.HolderLookup;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;
import java.util.ArrayList;

@Mixin(value=BasinRecipe.class,remap=false)
public abstract class BasinCraftWearMixin {
    // Create's first pass computes the exact consumed counts. Cancel here before its second pass extracts.
    @Inject(method="apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;Z)Z",
        at=@At(value="INVOKE", target="Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;acceptOutputs(Ljava/util/List;Ljava/util/List;Z)Z"),
        cancellable=true)
    private static void faults$storage(BasinBlockEntity basin, Recipe<?> recipe, boolean simulate, CallbackInfoReturnable<Boolean> cir,
                                       @Share("faults$ingredients") LocalRef<List<ItemStack>> captured) {
        if (captured.get() != null && captured.get().size() >= 2 && basin.getLevel() != null
            && dev.createfaults.precision.BatchPacking.conflicts(recipe.getResultItem(basin.getLevel().registryAccess()), captured.get()))
            cir.setReturnValue(false);
    }
    @Inject(method="apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;Z)Z",
        at=@At("HEAD"), cancellable=true)
    private static void faults$validateBatch(BasinBlockEntity basin, Recipe<?> recipe, boolean simulate,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (recipe instanceof RoughMixingRecipe blend && !blend.stillMatches(basin)) cir.setReturnValue(false);
        // Prefer native dust or plate even if it arrived after the mixer cached an alternative.
        if (!(recipe instanceof ShapelessRecipe shapeless)) return;
        for (var ingredient : shapeless.getIngredients()) {
            if (!ingredient.isCustom() || !(ingredient.getCustomIngredient() instanceof ByproductIngredient substitute)) continue;
            var stock = basin.getInputInventory();
            for (int i = 0; i < stock.getSlots(); i++) {
                if (substitute.isOriginal(stock.getStackInSlot(i)) && !stock.extractItem(i, 1, true).isEmpty()) {
                    cir.setReturnValue(false);
                    return;
                }
            }
        }
    }

    @WrapOperation(method="apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;Z)Z",at=@At(value="NEW",target="com/simibubi/create/foundation/recipe/DummyCraftingContainer"))
    private static DummyCraftingContainer faults$capture(IItemHandler inventory,int[] consumed,Operation<DummyCraftingContainer> original,@Share("faults$ingredients") LocalRef<List<ItemStack>> captured) {
        // Create's dummy container has a 0x0 grid: asCraftInput() is empty despite its inventory.
        var inputs=new ArrayList<ItemStack>();
        for(int i=0;i<consumed.length;i++) if(consumed[i]>0) inputs.add(inventory.getStackInSlot(i).copyWithCount(consumed[i]));
        captured.set(inputs); return original.call(inventory,consumed);
    }
    @WrapOperation(method="apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;Z)Z",at=@At(value="INVOKE",target="Lcom/simibubi/create/content/processing/basin/BasinRecipe;rollResults(Lnet/minecraft/util/RandomSource;)Ljava/util/List;"))
    private static List<ItemStack> faults$processing(BasinRecipe recipe,RandomSource random,Operation<List<ItemStack>> original,@Share("faults$ingredients") LocalRef<List<ItemStack>> captured) {
        return MachineItems.withInputs(captured.get(), () -> original.call(recipe,random));
    }
    @WrapOperation(method="apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;Z)Z",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/crafting/Recipe;getResultItem(Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack faults$crafting(Recipe<?> recipe,HolderLookup.Provider lookup,Operation<ItemStack> original,@Share("faults$ingredients") LocalRef<List<ItemStack>> captured) {
        return MachineItems.craft(original.call(recipe,lookup),captured.get());
    }
}
