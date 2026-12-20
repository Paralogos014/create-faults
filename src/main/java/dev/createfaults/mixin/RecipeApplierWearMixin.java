package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.foundation.recipe.RecipeApplier;
import com.simibubi.create.content.processing.recipe.ProcessingRecipe;
import dev.createfaults.integration.MachineItems;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import java.util.List;

@Mixin(value=RecipeApplier.class,remap=false)
public abstract class RecipeApplierWearMixin {
    @WrapMethod(method="applyRecipeOn(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/crafting/Recipe;Z)Ljava/util/List;")
    private static List<ItemStack> faults$inherit(Level level,ItemStack input,Recipe<?> recipe,boolean leftovers,Operation<List<ItemStack>> original) {
        // Processing recipes roll once per input and already decorate results at roll time.
        // Reprocessing their merged list would also decorate returned buckets and tools.
        return MachineItems.withInputs(List.of(input.copyWithCount(1)),()->{
            var output=original.call(level,input,recipe,leftovers);
            return recipe instanceof ProcessingRecipe<?,?> ? output : MachineItems.processResults(output);
        });
    }
}
