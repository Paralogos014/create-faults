package dev.createfaults.mixin;

import com.simibubi.create.content.kinetics.steamEngine.SteamEngineBlockEntity;
import dev.createfaults.api.FaultApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = SteamEngineBlockEntity.class, remap = false)
public abstract class SteamEngineBlockEntityMixin {
    @ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/kinetics/steamEngine/PoweredShaftBlockEntity;update(Lnet/minecraft/core/BlockPos;IF)V"), index = 2)
    private float createFaults$engineOutput(float efficiency) {
        return efficiency * (float) FaultApi.efficiency((SteamEngineBlockEntity) (Object) this);
    }
}
