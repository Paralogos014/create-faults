package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.kinetics.saw.SawBlockEntity;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.Precision;
import dev.createfaults.precision.ProcessingClock;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(value = SawBlockEntity.class, remap = false)
public abstract class SawPrecisionMixin {
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;clamp(FFF)F"))
    private float faults$cuttingProgress(float amount) {
        return ProcessingClock.progress((SawBlockEntity) (Object) this, amount);
    }

    @WrapMethod(method = "applyRecipe")
    private void faults$cut(Operation<Void> original) {
        var saw = (SawBlockEntity) (Object) this;
        var input = saw.inventory.getStackInSlot(0).copyWithCount(1);
        Precision.withMachine(saw, () -> MachineItems.withInputs(List.of(input), original::call));
    }

    // Stonecutting and woodcutting bypass ProcessingRecipe.rollResults.
    @WrapOperation(method = "applyRecipe", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/crafting/Recipe;getResultItem(Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack faults$single(Recipe<?> recipe, HolderLookup.Provider registries, Operation<ItemStack> original) {
        return MachineItems.processResults(List.of(original.call(recipe, registries))).getFirst();
    }
}
