package dev.createfaults.persistencetest.mixin;

import dev.createfaults.persistencetest.SaveInterruptionProbe;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.storage.region.SubLevelStorageFile", remap = false)
public abstract class SableSaveProbeMixin {
    @Shadow @Final private Path path;
    @Shadow @Final private FileChannel file;
    @Inject(method = "write(ILjava/nio/ByteBuffer;)V", at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/sublevel/storage/region/SubLevelStorageFile;writeHeader()V"))
    private void before(int index, ByteBuffer buffer, CallbackInfo ci) throws Exception {
        SaveInterruptionProbe.hit("sable", "before", path, file);
    }
    @Inject(method = "write(ILjava/nio/ByteBuffer;)V", at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/sublevel/storage/region/SubLevelStorageFile;writeHeader()V", shift = At.Shift.AFTER))
    private void after(int index, ByteBuffer buffer, CallbackInfo ci) throws Exception {
        SaveInterruptionProbe.hit("sable", "after", path, file);
    }
}
