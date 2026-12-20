package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.Precision;
import dev.createfaults.precision.ProcessingClock;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;

@Mixin(value=MillstoneBlockEntity.class,remap=false)
public abstract class MillstoneCraftWearMixin {
    @Shadow(remap=false) public ItemStackHandler inputInv;
    @ModifyReturnValue(method = "getProcessingSpeed", at = @At("RETURN"))
    private int faults$millingProgress(int amount) {
        return ProcessingClock.progress((MillstoneBlockEntity) (Object) this, amount);
    }

    @WrapMethod(method="process")
    private void faults$inherit(Operation<Void> original) {
        var input=inputInv.getStackInSlot(0).copyWithCount(1);
        Precision.withMachine((MillstoneBlockEntity)(Object)this,
            () -> MachineItems.withInputs(List.of(input),original::call));
    }
}
