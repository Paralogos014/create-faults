package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.kinetics.crafter.MechanicalCrafterBlockEntity;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import dev.createfaults.precision.Precision;
import dev.createfaults.precision.ProcessingClock;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = MechanicalCrafterBlockEntity.class, remap = false)
public abstract class MechanicalCrafterPrecisionMixin {
    @ModifyReturnValue(method = "getCountDownSpeed", at = @At("RETURN"))
    private int faults$craftProgress(int amount) {
        return ProcessingClock.progress((MechanicalCrafterBlockEntity) (Object) this, amount);
    }

    // Only the last crafter in a chain combines the assembled grid into a result.
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/kinetics/crafter/RecipeGridHandler;tryToApplyRecipe(Lnet/minecraft/world/level/Level;Lcom/simibubi/create/content/kinetics/crafter/RecipeGridHandler$GroupedItems;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack faults$assemble(Level level, RecipeGridHandler.GroupedItems inputs, Operation<ItemStack> original) {
        return Precision.withMachine((MechanicalCrafterBlockEntity) (Object) this, () -> original.call(level, inputs));
    }
}
