package dev.createfaults.persistencetest.mixin;

import dev.createfaults.persistencetest.SaveInterruptionProbe;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;

@Mixin(RegionFile.class)
public abstract class RegionSaveProbeMixin {
    @Shadow @Final private Path path;
    @Shadow @Final private FileChannel file;
    @Inject(method = "write", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/RegionFile;writeHeader()V"))
    private void before(ChunkPos pos, ByteBuffer buffer, CallbackInfo ci) throws Exception {
        if (pos.x == 64 && pos.z == 64) SaveInterruptionProbe.hit("region", "before", path, file);
    }
    @Inject(method = "write", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/RegionFile;writeHeader()V", shift = At.Shift.AFTER))
    private void after(ChunkPos pos, ByteBuffer buffer, CallbackInfo ci) throws Exception {
        if (pos.x == 64 && pos.z == 64) SaveInterruptionProbe.hit("region", "after", path, file);
    }
}
