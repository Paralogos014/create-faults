package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.kinetics.deployer.*;
import com.simibubi.create.content.kinetics.belt.transport.TransportedItemStack;
import com.simibubi.create.content.kinetics.belt.behaviour.TransportedItemStackHandlerBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.Precision;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import java.util.List;

@Mixin(value=BeltDeployerCallbacks.class,remap=false)
public abstract class DeployerCraftWearMixin {
    @WrapMethod(method="activate")
    private static void faults$inherit(TransportedItemStack stack,TransportedItemStackHandlerBehaviour handler,DeployerBlockEntity deployer,Recipe<?> recipe,Operation<Void> original) {
        var held=deployer.getPlayer().getMainHandItem();
        boolean consumed=!(recipe instanceof ItemApplicationRecipe application && application.shouldKeepHeldItem()) && held.getMaxDamage()<=0;
        // RecipeApplier captures the transported stack. Only add the consumed tool here.
        var extra=consumed?List.of(held.copyWithCount(1)):List.<ItemStack>of();
        Precision.withMachine(deployer, () -> MachineItems.withInputs(extra,()->original.call(stack,handler,deployer,recipe)));
    }
}
