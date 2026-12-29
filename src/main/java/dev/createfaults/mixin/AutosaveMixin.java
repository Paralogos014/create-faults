package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.integration.PlayerSaveBuffer;
import dev.createfaults.integration.ProgressPreparation;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class AutosaveMixin {
    @Shadow private int ticksUntilAutosave;
    @Unique private boolean faults$staged;
    @Unique private int faults$publicationTick = -1;

    // Bound both time and memory. Use the current list only, never retain a player on the server.
    // A changed list can invalidate a preview. The committed snapshot is always independent of live players.
    @Inject(method = "tickServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;tickChildren(Ljava/util/function/BooleanSupplier;)V",
        shift = At.Shift.AFTER), require = 0)
    private void faults$prepare(CallbackInfo ci) {
        var server = (MinecraftServer)(Object)this;
        if (server.getPlayerList() instanceof dev.createfaults.integration.PlayerPublication publication) {
            publication.faults$publishPlayers();
            faults$publicationTick = server.getTickCount();
        }
        if (ticksUntilAutosave < 2 || ticksUntilAutosave > 129) return;
        if (!server.isDedicatedServer() || !server.isSameThread() || !PlayerSaveBuffer.preparationsEnabled()) return;
        var players = server.getPlayerList().getPlayers();
        int index = ticksUntilAutosave - 2;
        if (players.size() < 2 || index >= players.size()) return;
        if (players.get(index).getAdvancements() instanceof ProgressPreparation preview) {
            faults$staged = true;
            preview.faults$prepareProgress();
        }
    }

    @WrapOperation(method = "tickServer", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;saveEverything(ZZZ)Z"))
    private boolean faults$auto(MinecraftServer server, boolean silent, boolean flush, boolean force,
                                Operation<Boolean> original) {
        try {
            if (flush || force || faults$publicationTick != server.getTickCount()
                || !server.isDedicatedServer() || !server.isSameThread() || server.getPlayerCount() < 2
                || Boolean.getBoolean("create_faults.vanillaPlayerSaves"))
                return original.call(server, silent, flush, force);
            return PlayerSaveBuffer.duringAutosave(() -> original.call(server, silent, flush, force));
        } finally {
            if (faults$staged) {
                faults$staged = false;
                for (var player : server.getPlayerList().getPlayers())
                    if (player.getAdvancements() instanceof ProgressPreparation preview) preview.faults$discardProgress();
            }
        }
    }
}
