package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.integration.PlayerJsonFiles;
import dev.createfaults.integration.PlayerSaveBuffer;
import net.minecraft.stats.ServerStatsCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;

@Mixin(ServerStatsCounter.class)
public abstract class StatSaveMixin implements dev.createfaults.integration.StatisticsSnapshot {
    @Shadow @Final private File file;
    @Shadow protected abstract String toJson();

    @Override public byte[] faults$statsBytes(java.nio.file.Path target) {
        if (!file.toPath().equals(target)) return null;
        String text = toJson();
        return text.length() <= dev.createfaults.integration.PlayerJournal.MAX_JSON ? text.getBytes(Charset.defaultCharset()) : null;
    }

    // The standard counter changes every tick. Avoid redundant parent creation checks, but
    // preserve the default charset and retry via Commons IO if the directory does not exist.
    @WrapOperation(method = "save", require = 0, at = @At(value = "INVOKE",
        target = "Lorg/apache/commons/io/FileUtils;writeStringToFile(Ljava/io/File;Ljava/lang/String;)V"))
    private void faults$saveCounter(File target, String text, Operation<Void> original) {
        if (PlayerSaveBuffer.coalesced() && PlayerJsonFiles.local(target.toPath()) && text.length() <= 65536) {
            byte[] bytes = text.getBytes(Charset.defaultCharset());
            try (var out = new FileOutputStream(target)) {
                out.write(bytes);
                return;
            } catch (IOException retryWithVanilla) {
                // Original call creates missing parents and propagates a persistent failure.
            }
        }
        original.call(target, text);
    }
}
