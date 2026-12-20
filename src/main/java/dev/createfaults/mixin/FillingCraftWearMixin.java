package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.fluids.spout.FillingBySpout;
import dev.createfaults.integration.MachineItems;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import java.util.List;

@Mixin(value=FillingBySpout.class,remap=false)
public abstract class FillingCraftWearMixin {
    @WrapMethod(method="fillItem")
    private static ItemStack faults$inherit(Level level,int amount,ItemStack input,FluidStack fluid,Operation<ItemStack> original) {
        // Filling recipes are decorated by rollResults. Generic fluid containers retain
        // their own components and must not be remanufactured when simply refilled.
        return MachineItems.withInputs(List.of(input.copyWithCount(1)),()->original.call(level,amount,input,fluid));
    }
}
