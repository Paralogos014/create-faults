package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.createfaults.integration.PlayerSaveBuffer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.attribute.FileAttribute;
import java.util.UUID;

@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageMixin {
    @WrapOperation(method = "save", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/Util;safeReplaceFile(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/nio/file/Path;)V"))
    private void faults$commit(Path current, Path temporary, Path backup, Operation<Void> original,
                               @Share("faults$new") LocalRef<Path> fresh) throws IOException {
        if (!PlayerSaveBuffer.preparationsEnabled() || !temporary.equals(fresh.get())) {
            original.call(current, temporary, backup);
            return;
        }
        if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) {
            PlayerSaveBuffer.publishFirst(temporary, current);
            return;
        }
        // Vanilla rotation removes the old backup first. Never start it for an inaccessible or invalid primary.
        if (!Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid player save target");
        // Same vanilla retry and rollback sequence, but suppress the success event on failed rotation.
        if (!net.minecraft.Util.safeReplaceOrMoveFile(current, temporary, backup, false))
            throw new IOException("Could not rotate player save");
    }

    // The two pinned calls are adjacent. The candidate is private to this invocation, including
    // reentrant saves. CREATE_NEW at the write site fails closed on any collision or existing link.
    @WrapOperation(method = "save", at = @At(value = "INVOKE",
        target = "Ljava/nio/file/Files;createTempFile(Ljava/nio/file/Path;Ljava/lang/String;Ljava/lang/String;[Ljava/nio/file/attribute/FileAttribute;)Ljava/nio/file/Path;"))
    private Path faults$temporary(Path folder, String prefix, String suffix, FileAttribute<?>[] attrs,
                                   Operation<Path> original, @Share("faults$new") LocalRef<Path> fresh) {
        if (!PlayerSaveBuffer.coalesced() || !folder.getFileSystem().equals(java.nio.file.FileSystems.getDefault())
            || attrs.length != 0 || !".dat".equals(suffix) || prefix.length() != 37 || !prefix.endsWith("-")
            || prefix.indexOf('/') >= 0 || prefix.indexOf('\\') >= 0)
            return original.call(folder, prefix, suffix, attrs);
        Path path = folder.resolve(prefix + UUID.randomUUID() + suffix);
        fresh.set(path);
        return path;
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"))
    private void faults$writeTemporary(CompoundTag data, Path path, Operation<Void> original,
                                        @Share("faults$new") LocalRef<Path> fresh) throws IOException {
        if (fresh.get() != null) {
            if (!fresh.get().equals(path)) throw new IOException("Unexpected player save temporary path");
            PlayerSaveBuffer.writeNewTemporary(path, stream -> NbtIo.writeCompressed(data, stream));
            return;
        }
        if (!PlayerSaveBuffer.active() || !path.getFileSystem().equals(java.nio.file.FileSystems.getDefault())) {
            original.call(data, path);
            return;
        }
        PlayerSaveBuffer.writeTemporary(path, stream -> NbtIo.writeCompressed(data, stream));
    }
}
