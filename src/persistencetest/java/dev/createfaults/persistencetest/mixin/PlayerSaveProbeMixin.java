package dev.createfaults.persistencetest.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.CreateFaults;
import dev.createfaults.persistencetest.SaveDetail;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Time the real synchronous player save, independently of the rest of the server tick. */
@Mixin(PlayerList.class)
public abstract class PlayerSaveProbeMixin {
    @Unique private long faults$start, faults$playerNanos, faults$statsNanos, faults$advNanos;

    @Inject(method = "saveAll", at = @At("HEAD"))
    private void faults$begin(CallbackInfo ci) {
        if (!"load_test".equals(System.getProperty("faults.persistencePhase"))) return;
        faults$playerNanos = faults$statsNanos = faults$advNanos = 0;
        faults$start = System.nanoTime();
    }

    @Inject(method = "saveAll", at = @At("RETURN"))
    private void faults$end(CallbackInfo ci) {
        if (faults$start == 0 || SaveDetail.stagedTick != 0) return;
        long elapsed = System.nanoTime() - faults$start;
        faults$start = 0;
        var self = (PlayerList)(Object)this;
        if (self.getPlayerCount() > 0) CreateFaults.LOGGER.info(
            "FAULTS_PLAYER_SAVE_TIMING tick={} users={} total={} player={} stats={} advancements={}",
            self.getServer().getTickCount(), self.getPlayerCount(), elapsed, faults$playerNanos, faults$statsNanos, faults$advNanos);
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/PlayerDataStorage;save(Lnet/minecraft/world/entity/player/Player;)V"))
    private void faults$player(PlayerDataStorage storage, Player player, Operation<Void> original) {
        long start = System.nanoTime();
        original.call(storage, player);
        faults$playerNanos += System.nanoTime() - start;
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE", target = "Lnet/minecraft/stats/ServerStatsCounter;save()V"))
    private void faults$stats(ServerStatsCounter stats, Operation<Void> original) {
        long start = System.nanoTime();
        original.call(stats);
        faults$statsNanos += System.nanoTime() - start;
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/PlayerAdvancements;save()V"))
    private void faults$advancements(PlayerAdvancements advancements, Operation<Void> original) {
        long start = System.nanoTime();
        original.call(advancements);
        faults$advNanos += System.nanoTime() - start;
        if (SaveDetail.start!=0 && ++SaveDetail.count == 1) SaveDetail.first=System.nanoTime()-SaveDetail.row;
    }
}
