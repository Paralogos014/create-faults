package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinOperatingBlockEntity;
import dev.createfaults.precision.Precision;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = BasinOperatingBlockEntity.class, remap = false)
public abstract class BasinOperatorPrecisionMixin {
    // Both capacity probes and the subsequent execution must see the same item components.
    @WrapOperation(method = "matchBasinRecipe", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/processing/basin/BasinRecipe;match(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;)Z"))
    private boolean faults$match(BasinBlockEntity basin, Recipe<?> recipe, Operation<Boolean> original) {
        return Precision.withMachine((BasinOperatingBlockEntity) (Object) this, () -> original.call(basin, recipe));
    }

    @WrapOperation(method = "applyBasinRecipe", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/processing/basin/BasinRecipe;apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;)Z"))
    private boolean faults$apply(BasinBlockEntity basin, Recipe<?> recipe, Operation<Boolean> original) {
        return Precision.withMachine((BasinOperatingBlockEntity) (Object) this, () -> original.call(basin, recipe));
    }
}
