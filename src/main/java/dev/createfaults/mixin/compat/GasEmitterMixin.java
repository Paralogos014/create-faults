package dev.createfaults.mixin.compat;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.api.FaultApi;
import dev.createfaults.api.FaultWorkProvider;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

@Pseudo
@Mixin(targets = {
    "dev.eriksonn.aeronautics.content.blocks.hot_air.hot_air_burner.HotAirBurnerBlockEntity",
    "dev.eriksonn.aeronautics.content.blocks.hot_air.steam_vent.SteamVentBlockEntity"
}, remap = false)
public abstract class GasEmitterMixin implements FaultWorkProvider {
    @Shadow(remap = false) public abstract boolean canOutputGas();
    @Shadow(remap = false) public abstract double getGasOutput();
    @Override public boolean createFaults$isWorking() { return canOutputGas() && getGasOutput() > 0; }

    @Inject(method = "getGasOutput", at = @At("RETURN"), cancellable = true)
    private void createFaults$gasOutput(CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(cir.getReturnValueD() * FaultApi.efficiency((SmartBlockEntity) (Object) this));
    }
    @Inject(method = "canOutputGas", at = @At("HEAD"), cancellable = true)
    private void createFaults$stopGas(CallbackInfoReturnable<Boolean> cir) {
        if (FaultApi.blocked((SmartBlockEntity) (Object) this)) cir.setReturnValue(false);
    }
    @Inject(method = "addToGoggleTooltip", at = @At("RETURN"), cancellable = true)
    private void createFaults$information(List<Component> tooltip, boolean sneaking, CallbackInfoReturnable<Boolean> cir) {
        var behaviour = ((SmartBlockEntity) (Object) this).getBehaviour(FaultBehaviour.TYPE);
        if (behaviour != null && behaviour.state() != null) {
            behaviour.addTooltip(tooltip);
            cir.setReturnValue(true);
        }
    }
}
