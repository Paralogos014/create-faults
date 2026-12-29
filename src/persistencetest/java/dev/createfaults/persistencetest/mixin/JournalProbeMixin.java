package dev.createfaults.persistencetest.mixin;

import dev.createfaults.integration.PlayerJournal;
import dev.createfaults.integration.PlayerCheckpoints;
import dev.createfaults.persistencetest.LoadAcceptance;
import dev.createfaults.persistencetest.SaveDetail;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=PlayerCheckpoints.class,remap=false)
public abstract class JournalProbeMixin {
    @Inject(method="capture",at=@At("HEAD"))
    private static void faults$start(CallbackInfoReturnable<PlayerJournal> ci) {
        if (SaveDetail.start != 0) SaveDetail.beginCapture();
    }

    @Inject(method="capture",at=@At("RETURN"))
    private static void faults$captured(PlayerList list, java.nio.file.Path dir, CallbackInfoReturnable<PlayerJournal> ci) {
        if (SaveDetail.start != 0 && ci.getReturnValue()!=null)
            SaveDetail.committed(list.getServer().getTickCount(),ci.getReturnValue());
    }

    @Inject(method={"playerBytes","statsBytes","progressBytes"},at=@At("HEAD"))
    private static void faults$beginField(CallbackInfoReturnable<byte[]> ci) { SaveDetail.row=System.nanoTime(); }

    @Inject(method="playerBytes",at=@At("RETURN"))
    private static void faults$player(CallbackInfoReturnable<byte[]> ci) {
        SaveDetail.playerBytes += System.nanoTime()-SaveDetail.row;
    }
    @Inject(method="statsBytes",at=@At("RETURN"))
    private static void faults$stats(CallbackInfoReturnable<byte[]> ci) {
        SaveDetail.stats += System.nanoTime()-SaveDetail.row;
    }
    @Inject(method="progressBytes",at=@At("RETURN"))
    private static void faults$progress(CallbackInfoReturnable<byte[]> ci) {
        SaveDetail.progressBytes += System.nanoTime()-SaveDetail.row;
        SaveDetail.count++;
    }

    @Inject(method="capture",at=@At(value="INVOKE",target="Ldev/createfaults/integration/PlayerJournal;begin(Ljava/nio/file/Path;Ljava/util/List;)Ldev/createfaults/integration/PlayerJournal;"))
    private static void faults$committing(CallbackInfoReturnable<PlayerJournal> ci) { SaveDetail.commitStart=System.nanoTime(); }

    @Inject(method="publishBatch",at=@At("HEAD"))
    private void faults$beginBatch(CallbackInfo ci) {
        if (SaveDetail.stagedTick != 0) SaveDetail.batchStart = System.nanoTime();
    }
    @Inject(method="publishBatch",at=@At("RETURN"))
    private void faults$finishBatch(PlayerList list, PlayerDataStorage storage, boolean flush, CallbackInfo ci) {
        if (SaveDetail.stagedTick != 0)
            LoadAcceptance.published(list.getServer().getTickCount(), !((PlayerCheckpoints)(Object)this).pending());
    }
}
