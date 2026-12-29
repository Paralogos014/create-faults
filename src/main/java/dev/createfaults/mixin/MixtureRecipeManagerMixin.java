package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.AllRecipeTypes;
import dev.createfaults.precision.MixtureIndex;
import dev.createfaults.precision.MixtureProcessing;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Collection;
import java.util.Optional;

/** Keep the native search, including cached recipes, authoritative. Never broaden Ingredient.test. */
@Mixin(RecipeManager.class)
public abstract class MixtureRecipeManagerMixin implements MixtureIndex.Owner {
    @Unique private volatile MixtureIndex faults$index;
    @Unique private volatile Object faults$generation = new Object();

    @Override public MixtureIndex faults$current() { return faults$index; }
    @Override public Object faults$generation() { return faults$generation; }
    @Override public void faults$install(MixtureIndex index) {
        faults$index = index;
        if (index == null) faults$generation = new Object();
    }

    @Inject(method = {"replaceRecipes", "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V"},
        at = @At("TAIL"))
    private void faults$reload(CallbackInfo ci) { MixtureIndex.invalidate((RecipeManager)(Object)this); }

    // Narrow only the collection traversed by the original stream. Preserve cached holders,
    // matches(), load order and sorting. A replaced search implementation needs no acceleration.
    @ModifyExpressionValue(method = {
        "getRecipeFor(Lnet/minecraft/world/item/crafting/RecipeType;Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/crafting/RecipeHolder;)Ljava/util/Optional;",
        "getRecipesFor"
    }, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/crafting/RecipeManager;byType(Lnet/minecraft/world/item/crafting/RecipeType;)Ljava/util/Collection;"), require = 0)
    private Collection<RecipeHolder<?>> faults$grid(Collection<RecipeHolder<?>> original, RecipeType<?> type,
                                                    RecipeInput input, Level level) {
        if (type != RecipeType.CRAFTING || level == null || input.getClass() != CraftingInput.class) return original;
        var grid = (CraftingInput) input;
        if (!MixtureIndex.marked(grid)) return original;
        return MixtureIndex.get((RecipeManager)(Object)this, level).nativeCandidates(original, grid);
    }

    @Unique
    private RecipeHolder<?> faults$fallback(RecipeType<?> type, RecipeInput input, Level level) {
        if (level == null) return null;
        if (type == RecipeType.CRAFTING && input instanceof CraftingInput grid)
            return MixtureIndex.craft((RecipeManager)(Object)this, level, grid);
        if ((Object)this != level.getRecipeManager()) return null;
        if ((type == RecipeType.SMELTING || type == RecipeType.BLASTING) && input instanceof SingleRecipeInput single)
            return dev.createfaults.precision.MixtureCooking.fallback(level, type, single);
        if (type == AllRecipeTypes.PRESSING.getType() || type == AllRecipeTypes.MILLING.getType())
            return MixtureProcessing.fallback(level, type, input);
        return null;
    }

    @ModifyReturnValue(method = "getRecipeFor(Lnet/minecraft/world/item/crafting/RecipeType;Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/crafting/RecipeHolder;)Ljava/util/Optional;",
        at = @At("RETURN"))
    private Optional<RecipeHolder<?>> faults$alternative(Optional<RecipeHolder<?>> normal, RecipeType<?> type,
                                                         RecipeInput input, Level level) {
        return normal.isPresent() ? normal : Optional.ofNullable(faults$fallback(type, input, level));
    }

    @ModifyReturnValue(method = "getRecipesFor", at = @At("RETURN"))
    private List<RecipeHolder<?>> faults$alternatives(List<RecipeHolder<?>> normal, RecipeType<?> type,
                                                      RecipeInput input, Level level) {
        if (normal.isEmpty()) {
            var result = faults$fallback(type, input, level);
            if (result != null) return new java.util.ArrayList<>(List.of(result));
        }
        return normal;
    }
}
