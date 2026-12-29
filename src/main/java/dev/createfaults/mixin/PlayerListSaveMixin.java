package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.integration.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
public abstract class PlayerListSaveMixin implements PlayerPublication {
    @Shadow @Final private PlayerDataStorage playerIo;
    @Unique private final PlayerCheckpoints faults$players = new PlayerCheckpoints();

    @Override public void faults$publishPlayers() {
        faults$players.publishBatch((PlayerList)(Object)this, playerIo, false);
    }

    @Inject(method = "saveAll", at = @At("HEAD"), cancellable = true)
    private void faults$checkpoint(CallbackInfo ci) {
        var list = (PlayerList)(Object)this;
        if (faults$players.failed() && list.getServer().isStopped()) {
            // Never rotate another generation over a failed commit while the crash handler closes the worlds.
            ci.cancel();
            return;
        }
        try {
            faults$players.drain(list, playerIo);
            if (faults$canGroup(list) && faults$players.checkpoint(list, playerIo)) {
                if (!PlayerSaveBuffer.active()) faults$players.drain(list, playerIo);
                ci.cancel();
            }
        } catch (IllegalStateException error) {
            if (!list.getServer().isStopped() || !faults$players.failed()) throw error;
            dev.createfaults.CreateFaults.LOGGER.error("Failed to save players on shutdown. Preserve playerdata and its journal for recovery", error);
            ci.cancel();
        }
    }

    @Unique private boolean faults$canGroup(PlayerList list) {
        return PlayerCheckpoints.enabled() && list.getPlayerCount() >= 2 && list.getServer().isDedicatedServer()
            && list.getServer().isSameThread();
    }

    @Inject(method = "load", at = @At("HEAD"))
    private void faults$beforeRead(CallbackInfoReturnable<?> ci) {
        if (faults$players.busy()) faults$players.drain((PlayerList)(Object)this, playerIo);
    }

    @WrapOperation(method = "remove", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/players/PlayerList;save(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void faults$leaving(PlayerList list, ServerPlayer leaving, Operation<Void> original) {
        if (faults$players.failed() && list.getServer().isStopped()) return;
        boolean busy = faults$players.busy();
        if (busy) faults$players.drain(list, playerIo);
        if (!faults$canGroup(list) || (!busy && !PlayerCheckpoints.inventoryChanged(leaving, playerIo))) {
            original.call(list, leaving);
            return;
        }
        // A transfer after the last snapshot can change both sides, even when publication has finished.
        if (faults$players.checkpoint(list, playerIo)) faults$players.drain(list, playerIo);
        else list.saveAll();
    }
}
