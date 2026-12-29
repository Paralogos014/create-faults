package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.createfaults.precision.MixtureSmelting;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractCookingRecipe.class)
public abstract class CookingShareMixin {
    @Shadow @Final protected RecipeType<?> type;
    @Shadow @Final protected ItemStack result;

    @ModifyReturnValue(method = "matches(Lnet/minecraft/world/item/crafting/SingleRecipeInput;Lnet/minecraft/world/level/Level;)Z",
        at = @At("RETURN"))
    private boolean faults$oreThreshold(boolean matches, SingleRecipeInput input, Level level) {
        if (!matches || type != RecipeType.SMELTING && type != RecipeType.BLASTING) return matches;
        return MixtureSmelting.permitsExtraction(input.item(), result);
    }
}
