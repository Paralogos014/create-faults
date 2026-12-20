package dev.createfaults.mixin;

import com.simibubi.create.content.fluids.spout.SpoutBlockEntity;
import com.simibubi.create.content.fluids.drain.ItemDrainBlockEntity;
import com.simibubi.create.content.kinetics.steamEngine.SteamEngineBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

@Mixin(value = {SpoutBlockEntity.class, ItemDrainBlockEntity.class, SteamEngineBlockEntity.class,
    com.simibubi.create.content.kinetics.steamEngine.PoweredShaftBlockEntity.class}, remap = false)
public abstract class NonKineticGogglesMixin {
    @Inject(method = "addToGoggleTooltip", at = @At("RETURN"), cancellable = true)
    private void createFaults$tooltip(List<Component> tooltip, boolean sneaking, CallbackInfoReturnable<Boolean> cir) {
        var fault = ((SmartBlockEntity) (Object) this).getBehaviour(FaultBehaviour.TYPE);
        if (fault != null && fault.state() != null) {
            fault.addTooltip(tooltip);
            cir.setReturnValue(true);
        }
    }
}
