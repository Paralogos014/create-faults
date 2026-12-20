package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import dev.createfaults.precision.ProcessingClock;
import dev.createfaults.precision.RoughMixingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = MechanicalMixerBlockEntity.class, remap = false)
public abstract class MixerClockMixin {
    // Scale the recipe timer after the logarithmic RPM calculation, once per batch.
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I"))
    private int faults$mixingDuration(int ticks) {
        return ProcessingClock.duration((MechanicalMixerBlockEntity) (Object) this, ticks);
    }

    // Keep native, data pack and brewing recipes ahead of coarse mixing.
    @ModifyReturnValue(method = "getMatchingRecipes", at = @At("RETURN"))
    private List<Recipe<?>> faults$roughMixing(List<Recipe<?>> matches) {
        if (!matches.isEmpty()) return matches;
        var candidate = RoughMixingRecipe.candidate((MechanicalMixerBlockEntity) (Object) this);
        if (candidate == null) return matches;
        var result = new ArrayList<>(matches);
        result.add(candidate);
        return result;
    }
}
