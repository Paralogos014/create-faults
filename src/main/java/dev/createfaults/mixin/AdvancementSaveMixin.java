package dev.createfaults.mixin;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.sugar.Local;
import dev.createfaults.integration.PlayerJsonFiles;
import dev.createfaults.integration.PlayerSaveBuffer;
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
public abstract class AdvancementSaveMixin {
    @Shadow @Final private static Gson GSON;
    @Shadow @Final private Path playerSavePath;

    // Use the exact vanilla codec result (including modded criteria and DataVersion).
    // Compare actual disk bytes. Nothing is cached across saves, reloads or players.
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
