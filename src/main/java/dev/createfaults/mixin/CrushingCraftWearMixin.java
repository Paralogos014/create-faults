package dev.createfaults.mixin;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelBlockEntity;
import com.simibubi.create.content.processing.recipe.ProcessingInventory;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.Precision;
import dev.createfaults.precision.ProcessingClock;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;

@Mixin(value=CrushingWheelControllerBlockEntity.class,remap=false)
public abstract class CrushingCraftWearMixin {
    @Shadow(remap=false) public ProcessingInventory inventory;
    // Only the item timer passes through this clamp. Entity physics use the unscaled speed.
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;clamp(FFF)F"))
    private float faults$crushingProgress(float amount) {
        var wheel = faults$coarserWheel((CrushingWheelControllerBlockEntity) (Object) this);
        return wheel == null ? amount : ProcessingClock.progress(wheel, amount);
    }

    @WrapMethod(method="applyRecipe")
    private void faults$inherit(Operation<Void> original) {
        var controller = (CrushingWheelControllerBlockEntity) (Object) this;
        var input = inventory.getStackInSlot(0).copyWithCount(1);
        var wheel = faults$coarserWheel(controller);
        MachineItems.withInputs(List.of(input), () -> {
            if (wheel == null) return original.call();
            return Precision.withMachine(wheel, () -> original.call());
        });
    }

    // Create's invisible controller carries the batch. The actual tools are the two
    // opposing wheels, with shaft axes perpendicular to both the gap and item flow.
    @Unique
    private static CrushingWheelBlockEntity faults$coarserWheel(CrushingWheelControllerBlockEntity controller) {
        var level = controller.getLevel();
        if (level == null) return null;
        var flow = controller.getBlockState().getValue(BlockStateProperties.FACING).getAxis();
        for (var side : Direction.values()) {
            if (side.getAxisDirection() != Direction.AxisDirection.POSITIVE || side.getAxis() == flow) continue;
            var a = controller.getBlockPos().relative(side);
            var b = controller.getBlockPos().relative(side.getOpposite());
            if (!level.isLoaded(a) || !level.isLoaded(b)
                || !(level.getBlockEntity(a) instanceof CrushingWheelBlockEntity left)
                || !(level.getBlockEntity(b) instanceof CrushingWheelBlockEntity right)) continue;
            var shaft = left.getBlockState().getValue(BlockStateProperties.AXIS);
            if (shaft == side.getAxis() || shaft == flow || shaft != right.getBlockState().getValue(BlockStateProperties.AXIS)
                || left.getSpeed() * right.getSpeed() >= 0) continue;
            return Precision.of(left) <= Precision.of(right) ? left : right;
        }
        return null;
    }
}
