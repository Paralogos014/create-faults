package dev.createfaults.mixin;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.sugar.Local;
import dev.createfaults.integration.PlayerJsonFiles;
import dev.createfaults.integration.PlayerSaveBuffer;
import dev.createfaults.integration.PreparedProgress;
import dev.createfaults.integration.ProgressPreparation;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import org.spongepowered.asm.mixin.Unique;
import net.minecraft.server.PlayerAdvancements;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

@Mixin(PlayerAdvancements.class)
public abstract class AdvancementSaveMixin implements ProgressPreparation {
    @Shadow @Final private static Gson GSON;
    @Shadow @Final private Path playerSavePath;
    @Shadow @Final private java.util.Map<AdvancementHolder, AdvancementProgress> progress;
    @Unique private PreparedProgress faults$prepared;

    @Override public void faults$prepareProgress() {
        faults$prepared = null;
        if (!PlayerJsonFiles.local(playerSavePath)) return;
        try {
            faults$prepared = PreparedProgress.build(progress, GSON);
        } catch (IOException | RuntimeException ignored) {
            // An oversized or unsupported record is saved by the original codec at the normal time.
        }
    }

    @Override public void faults$discardProgress() { faults$prepared = null; }

    @Override public byte[] faults$progressBytes(Path target) throws IOException {
        if (!playerSavePath.equals(target)) return null;
        var prepared = faults$prepared;
        faults$prepared = null;
        if (prepared != null) {
            byte[] matched = prepared.match(progress);
            if (matched != null) return matched;
        }
        return PreparedProgress.atCheckpoint(progress, GSON);
    }

    @Inject(method = {"reload", "stopListening"}, at = @At("HEAD"))
    private void faults$forgetProgress(CallbackInfo ci) { faults$prepared = null; }

    @Inject(method = "save", at = @At("HEAD"), cancellable = true)
    private void faults$reusePrepared(CallbackInfo ci) {
        var prepared = faults$prepared;
        faults$prepared = null;
        if (prepared == null || !PlayerSaveBuffer.coalesced() || !PlayerSaveBuffer.preparationsEnabled()) return;
        try {
            byte[] bytes = prepared.match(progress);
            if (bytes == null) return;
            PlayerJsonFiles.update(playerSavePath, bytes);
            ci.cancel();
        } catch (IOException | RuntimeException retryWithVanilla) {
            // Drop the snapshot and let the full serialization path handle the failure.
        }
    }

    // Use the exact vanilla codec result (including modded criteria and DataVersion).
    // Compare actual disk bytes even on a cache hit.
    @Inject(method = "save", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/FileUtil;createDirectoriesSafe(Ljava/nio/file/Path;)V"),
        cancellable = true, require = 0)
    private void faults$saveJson(CallbackInfo ci, @Local JsonElement json) throws IOException {
        if (!PlayerSaveBuffer.coalesced() || !PlayerJsonFiles.local(playerSavePath)
            || !Files.isDirectory(playerSavePath.getParent(), LinkOption.NOFOLLOW_LINKS)) return;
        // Very large advancement files keep vanilla's streaming implementation.
        if (!json.isJsonObject() || json.getAsJsonObject().size() > 256) return;
        byte[] bytes;
        try {
            var writer = new PlayerJsonFiles.Preview();
            GSON.toJson(json, GSON.newJsonWriter(writer));
            bytes = writer.utf8();
        } catch (PlayerJsonFiles.TooLarge oversized) {
            return;
        }
        if (PlayerSaveBuffer.preparationsEnabled()) {
            try {
                PlayerJsonFiles.update(playerSavePath, bytes);
                ci.cancel();
            } catch (IOException retryWithVanilla) {
                // Keep the original directory creation and error handling.
            }
            return;
        }
        if (PlayerJsonFiles.unchanged(playerSavePath, bytes)) {
            ci.cancel();
            return;
        }
        // Vanilla also opens this file with CREATE, TRUNCATE_EXISTING and WRITE.
        // Leave directory creation, unusual paths and error reporting to the original save.
        try {
            Files.write(playerSavePath, bytes, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
            ci.cancel();
        } catch (IOException retryWithVanilla) {
            // Return to the original code, which also handles concurrent directory removal.
        }
    }
}
