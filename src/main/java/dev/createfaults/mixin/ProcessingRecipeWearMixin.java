package dev.createfaults.mixin;
import com.simibubi.create.content.processing.recipe.ProcessingRecipe;
import dev.createfaults.integration.MachineItems;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

@Mixin(value=ProcessingRecipe.class,remap=false)
public abstract class ProcessingRecipeWearMixin {
    @Inject(method="rollResults(Ljava/util/List;Lnet/minecraft/util/RandomSource;)Ljava/util/List;",at=@At("RETURN"),cancellable=true)
    private void faults$inherit(CallbackInfoReturnable<List<ItemStack>> cir) {
        cir.setReturnValue(MachineItems.processResults(cir.getReturnValue(),
            (Object)this instanceof com.simibubi.create.content.kinetics.press.PressingRecipe
                && !dev.createfaults.precision.MixtureProcessing.isSubstitute(this)));
    }
}
