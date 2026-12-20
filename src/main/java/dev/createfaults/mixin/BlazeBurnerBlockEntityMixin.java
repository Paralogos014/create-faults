package dev.createfaults.mixin;

import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlockEntity;
import dev.createfaults.api.FaultApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BlazeBurnerBlockEntity.class, remap = false)
public abstract class BlazeBurnerBlockEntityMixin implements com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation {
    @Override
    public boolean addToGoggleTooltip(java.util.List<net.minecraft.network.chat.Component> tooltip, boolean sneaking) {
        var fault = ((BlazeBurnerBlockEntity) (Object) this).getBehaviour(dev.createfaults.integration.FaultBehaviour.TYPE);
        if (fault == null || fault.state() == null) return false;
        fault.addTooltip(tooltip);
        return true;
    }
    @ModifyVariable(method = "setBlockHeat", at = @At("HEAD"), argsOnly = true)
    private BlazeBurnerBlock.HeatLevel createFaults$heat(BlazeBurnerBlock.HeatLevel heat) {
        double efficiency = FaultApi.efficiency((BlazeBurnerBlockEntity) (Object) this);
        // NONE represents an empty cage and would lose the captured blaze on mining.
        if (efficiency == 0) return BlazeBurnerBlock.HeatLevel.SMOULDERING;
        if (efficiency < 1 && heat.ordinal() > BlazeBurnerBlock.HeatLevel.SMOULDERING.ordinal())
            return BlazeBurnerBlock.HeatLevel.values()[heat.ordinal() - 1];
        return heat;
    }
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/foundation/blockEntity/SmartBlockEntity;tick()V", shift = At.Shift.AFTER), cancellable = true)
    private void createFaults$pauseFuel(CallbackInfo ci) {
        var burner = (BlazeBurnerBlockEntity) (Object) this;
        if (FaultApi.blocked(burner)) {
            if (burner.getLevel() != null && !burner.getLevel().isClientSide) burner.updateBlockState();
            ci.cancel();
        }
    }
}
