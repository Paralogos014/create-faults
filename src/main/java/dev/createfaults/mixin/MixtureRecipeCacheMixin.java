package dev.createfaults.mixin;

import dev.createfaults.precision.MixtureIndex;
import net.minecraft.world.item.crafting.RecipeCache;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.ref.WeakReference;

/** Vanilla handles manager replacement. Also drop cached hits and misses on an in-place reload. */
@Mixin(RecipeCache.class)
public abstract class MixtureRecipeCacheMixin {
    @Shadow private WeakReference<RecipeManager> cachedRecipeManager;
    @Unique private Object faults$generation;

    @Inject(method = "validateRecipeManager", at = @At("HEAD"))
    private void faults$refresh(Level level, CallbackInfo ci) {
        var current = ((MixtureIndex.Owner)level.getRecipeManager()).faults$generation();
        if (current != faults$generation) {
            cachedRecipeManager.clear();
            faults$generation = current;
        }
    }
}
