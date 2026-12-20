package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.kinetics.belt.transport.TransportedItemStack;
import com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity;
import dev.createfaults.precision.Precision;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

@Mixin(value = MechanicalPressBlockEntity.class, remap = false)
public abstract class PressPrecisionMixin {
    @WrapMethod(method = "tryProcessInWorld")
    private boolean faults$world(ItemEntity input, boolean simulate, Operation<Boolean> original) {
        if (simulate) return original.call(input, true);
        return Precision.withMachine((MechanicalPressBlockEntity) (Object) this, () -> original.call(input, false));
    }

    @WrapMethod(method = "tryProcessOnBelt")
    private boolean faults$belt(TransportedItemStack input, List<ItemStack> results, boolean simulate, Operation<Boolean> original) {
        if (simulate) return original.call(input, results, true);
        return Precision.withMachine((MechanicalPressBlockEntity) (Object) this, () -> original.call(input, results, false));
    }
}
