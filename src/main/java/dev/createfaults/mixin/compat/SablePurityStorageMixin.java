package dev.createfaults.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** Sable 2.0.6 saves attachments on the plot but loads them from individual chunk tags. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot", remap = false)
public abstract class SablePurityStorageMixin {
    @WrapOperation(method = "save", at = @At(value = "INVOKE", target =
        "Ldev/ryanhcode/sable/platform/SablePlotPlatform;writeChunkAttachments(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/level/chunk/LevelChunk;)V"))
    private void faults$saveAssays(@Coerce Object platform, CompoundTag target, RegistryAccess registries, LevelChunk chunk,
                                   Operation<Void> original, @Local(name = "chunkTag") CompoundTag chunkTag) {
        original.call(platform, target, registries, chunk);
        if (target == chunkTag) return; // Upstream has already switched to the correct tag.
        // Move only our attachment. Leave other mods' data and Sable's light data untouched.
        var root = target.getCompound("neoforge:attachments");
        String id = "create_faults:placed_materials";
        if (!root.contains(id, Tag.TAG_COMPOUND)) return;
        var local = chunkTag.getCompound("neoforge:attachments");
        local.put(id, root.getCompound(id));
        chunkTag.put("neoforge:attachments", local);
        root.remove(id);
        if (root.isEmpty()) target.remove("neoforge:attachments");
    }
}
