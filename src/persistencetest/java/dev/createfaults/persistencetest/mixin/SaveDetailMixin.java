package dev.createfaults.persistencetest.mixin;

import dev.createfaults.persistencetest.SaveDetail;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalLongRef;

@Mixin(MinecraftServer.class)
public abstract class SaveDetailMixin {
    @Inject(method = "saveEverything", at = @At("HEAD"))
    private void faults$begin(CallbackInfoReturnable<Boolean> ci) {
        if ("load_test".equals(System.getProperty("faults.persistencePhase"))) SaveDetail.begin();
    }
    @Inject(method = "saveAllChunks", at = @At("HEAD"))
    private void faults$level(CallbackInfoReturnable<Boolean> ci) {
        if (SaveDetail.start != 0) SaveDetail.world = System.nanoTime();
    }
    @Inject(method = "saveEverything", at = @At("RETURN"))
    private void faults$end(CallbackInfoReturnable<Boolean> ci) {
        if (SaveDetail.start != 0) {
            SaveDetail.world = System.nanoTime() - SaveDetail.world;
            SaveDetail.end(((MinecraftServer)(Object)this).getTickCount());
        }
    }

    @Mixin(value=PlayerDataStorage.class,priority=950)
    public abstract static class MainFile {
        @Inject(method = "save", at = @At("HEAD"))
        private void faults$start(CallbackInfo ci) {
            if (SaveDetail.start != 0) SaveDetail.row = System.nanoTime();
        }
        @Inject(method = "save", at = @At(value="INVOKE",target="Ljava/io/File;toPath()Ljava/nio/file/Path;"))
        private void faults$nbt(CallbackInfo ci) {
            if (SaveDetail.start != 0) SaveDetail.serialize += System.nanoTime() - SaveDetail.row;
        }
        @Inject(method = "save", at = @At(value="INVOKE",target="Lnet/minecraft/Util;safeReplaceFile(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/nio/file/Path;)V"))
        private void faults$rotate(CallbackInfo ci, @Share("rotation") LocalLongRef time) {
            if (SaveDetail.start != 0) time.set(System.nanoTime());
        }
        @Inject(method = "save", at = @At(value="INVOKE",target="Lnet/neoforged/neoforge/event/EventHooks;firePlayerSavingEvent(Lnet/minecraft/world/entity/player/Player;Ljava/io/File;Ljava/lang/String;)V"))
        private void faults$rotated(CallbackInfo ci, @Share("rotation") LocalLongRef time) {
            if (SaveDetail.start != 0) SaveDetail.replace += System.nanoTime() - time.get();
        }
    }

    @Mixin(value=dev.createfaults.integration.PreparedProgress.class, remap=false)
    public abstract static class Prepared {
        @Inject(method="build", at=@At("HEAD"))
        private static void faults$startPreview(CallbackInfoReturnable<dev.createfaults.integration.PreparedProgress> ci) {
            SaveDetail.prepStarted = System.nanoTime();
        }
        @Inject(method="build", at=@At("RETURN"))
        private static void faults$madePreview(CallbackInfoReturnable<dev.createfaults.integration.PreparedProgress> ci) {
            if (ci.getReturnValue() != null && "load_test".equals(System.getProperty("faults.persistencePhase"))) {
                long time = System.nanoTime() - SaveDetail.prepStarted;
                SaveDetail.prepared++;
                SaveDetail.prepTotal += time;
                SaveDetail.maxPrep = Math.max(SaveDetail.maxPrep, time);
                SaveDetail.observe(ci.getReturnValue());
            }
        }
        @Inject(method="match", at=@At("RETURN"))
        private void faults$match(CallbackInfoReturnable<byte[]> ci) {
            if (ci.getReturnValue() != null && SaveDetail.start != 0) SaveDetail.matched++;
        }
    }

    @Mixin(ServerStatsCounter.class)
    public abstract static class Counters {
        @Inject(method = "save", at = @At("HEAD"))
        private void faults$start(CallbackInfo ci, @Share("timer") LocalLongRef time) { time.set(System.nanoTime()); }
        @Inject(method = "save", at = @At(value="INVOKE",target="Lnet/minecraft/stats/ServerStatsCounter;toJson()Ljava/lang/String;",shift=At.Shift.AFTER))
        private void faults$json(CallbackInfo ci, @Share("timer") LocalLongRef time) {
            if (SaveDetail.start != 0) SaveDetail.stats += System.nanoTime()-time.get();
        }
    }

    @Mixin(value=PlayerAdvancements.class, priority=990)
    public abstract static class Progress {
        @Inject(method = "save", at = @At("HEAD"))
        private void faults$start(CallbackInfo ci, @Share("timer") LocalLongRef time) { time.set(System.nanoTime()); }
        @Inject(method = "save", at = @At(value="INVOKE",target="Lnet/minecraft/FileUtil;createDirectoriesSafe(Ljava/nio/file/Path;)V"))
        private void faults$json(CallbackInfo ci, @Share("timer") LocalLongRef time) {
            if (SaveDetail.start != 0) SaveDetail.progress += System.nanoTime()-time.get();
        }
    }
}
