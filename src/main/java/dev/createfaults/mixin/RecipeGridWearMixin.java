package dev.createfaults.mixin;
import com.simibubi.create.content.kinetics.crafter.*;
import dev.createfaults.integration.MachineItems;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=RecipeGridHandler.class,remap=false)
public abstract class RecipeGridWearMixin {
    @Inject(method="tryToApplyRecipe",at=@At("RETURN"),cancellable=true)
    private static void faults$inherit(Level level,RecipeGridHandler.GroupedItems items,CallbackInfoReturnable<ItemStack> cir) {
        cir.setReturnValue(MachineItems.craft(cir.getReturnValue(),MechanicalCraftingInput.of(items)));
    }
}
