package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.integration.PlayerSaveBuffer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
public abstract class AutosaveMixin {
    @WrapOperation(method = "tickServer", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;saveEverything(ZZZ)Z"))
    private boolean faults$auto(MinecraftServer server, boolean silent, boolean flush, boolean force,
                                Operation<Boolean> original) {
        if (flush || force || !server.isDedicatedServer() || !server.isSameThread() || server.getPlayerCount() < 2
            || Boolean.getBoolean("create_faults.vanillaPlayerSaves"))
            return original.call(server, silent, flush, force);
        return PlayerSaveBuffer.duringAutosave(() -> original.call(server, silent, flush, force));
    }
}
