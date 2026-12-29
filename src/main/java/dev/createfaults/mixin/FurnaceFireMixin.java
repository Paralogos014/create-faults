package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createfaults.furnace.FurnaceFire;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class FurnaceFireMixin {
    @Shadow int litTime;
    @Shadow int litDuration;
    @Shadow int cookingProgress;
    @Shadow int cookingTotalTime;

    @Unique private final FurnaceFire faults$fire = new FurnaceFire();

    @Unique private static boolean faults$enabled(AbstractFurnaceBlockEntity furnace) {
        return furnace.getClass() == FurnaceBlockEntity.class || furnace.getClass() == BlastFurnaceBlockEntity.class;
    }

    @Inject(method = "serverTick", at = @At("HEAD"))
    private static void faults$begin(Level level, BlockPos pos, BlockState state,
                                     AbstractFurnaceBlockEntity furnace, CallbackInfo ci) {
        if (!faults$enabled(furnace)) return;
        var self = (FurnaceFireMixin)(Object) furnace;
        var fire = self.faults$fire;
        if (fire.active()) {
            // Vanilla decrements before ignition. One remaining tick means the previous
            // working tick was the last one, including any diamond extension.
            if (self.litTime <= 1) fire.ignite(ItemStack.EMPTY, 0);
            level.blockEntityChanged(pos);
        }
        if (furnace.getItem(0).isEmpty() && furnace.getItem(2).isEmpty()) fire.clearBatch();
    }

    // Only this positive-duration call in the real ticker consumes fuel. The preview
    // calls made by loadAdditional, getBurnTime and inventory simulations do nothing.
    @WrapOperation(method = "serverTick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;getBurnDuration(Lnet/minecraft/world/item/ItemStack;)I"))
    private static int faults$ignite(AbstractFurnaceBlockEntity furnace, ItemStack fuel, Operation<Integer> original) {
        int ticks = original.call(furnace, fuel);
        if (ticks > 0 && faults$enabled(furnace))
            ((FurnaceFireMixin)(Object) furnace).faults$fire.ignite(fuel, ticks);
        return ticks;
    }

    @WrapOperation(method = {"canBurn", "burn"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/item/crafting/AbstractCookingRecipe;assemble(Lnet/minecraft/world/item/crafting/SingleRecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack faults$assemble(AbstractCookingRecipe recipe, SingleRecipeInput input,
            HolderLookup.Provider lookup, Operation<ItemStack> original, RegistryAccess registry,
            RecipeHolder<?> holder, NonNullList<ItemStack> slots, int limit, AbstractFurnaceBlockEntity furnace) {
        if (!faults$enabled(furnace)) return original.call(recipe, input, lookup);
        var fire = ((FurnaceFireMixin)(Object) furnace).faults$fire;
        var cached = fire.cached(recipe, input.item());
        if (cached != null) return cached;
        return fire.assemble(recipe, input.item(), original.call(recipe, input, lookup), furnace);
    }

    // Ordinal 0 checks ignition, ordinal 1 is the only check that advances real work.
    @WrapOperation(method = "serverTick", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;canBurn(Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/item/crafting/RecipeHolder;Lnet/minecraft/core/NonNullList;ILnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)Z"))
    private static boolean faults$work(RegistryAccess registry, RecipeHolder<?> recipe, NonNullList<ItemStack> slots,
            int limit, AbstractFurnaceBlockEntity furnace, Operation<Boolean> original) {
        boolean working = original.call(registry, recipe, slots, limit, furnace);
        if (!faults$enabled(furnace)) return working;
        var self = (FurnaceFireMixin)(Object) furnace;
        var fire = self.faults$fire;
        var id = recipe == null ? null : recipe.id();
        if (working && fire.duration() > 0 && self.cookingTotalTime != fire.duration()) {
            self.cookingTotalTime = fire.duration();
            self.cookingProgress = Math.min(self.cookingProgress, fire.duration() - 1);
        }
        if (fire.finishing() && (!working || !fire.mayFinish(id, slots.get(0), self.litTime,
                self.cookingProgress, self.cookingTotalTime))) {
            self.litTime = 0;
            fire.ignite(ItemStack.EMPTY, 0);
            return false;
        }
        if (fire.active()) {
            self.litTime += fire.extraHeat(working, id, slots.get(0), self.litTime,
                self.cookingProgress, self.cookingTotalTime);
            // Vanilla checks equality after incrementing. Discard rather than carry overflow.
            if (working && fire.rush() && self.cookingProgress < self.cookingTotalTime - 1)
                self.cookingProgress++;
        }
        return working;
    }

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void faults$save(CompoundTag tag, HolderLookup.Provider lookup, CallbackInfo ci) {
        var furnace = (AbstractFurnaceBlockEntity)(Object) this;
        if (faults$enabled(furnace)) faults$fire.save(tag, furnace.getItem(0));
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void faults$load(CompoundTag tag, HolderLookup.Provider lookup, CallbackInfo ci) {
        var furnace = (AbstractFurnaceBlockEntity)(Object) this;
        if (!faults$enabled(furnace)) return;
        litTime = faults$fire.load(tag, furnace.getItem(0));
        if (faults$fire.active()) litDuration = tag.getCompound(FurnaceFire.KEY).getInt("Base");
    }
}
