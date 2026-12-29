package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureIndex;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Mixture cuts exist only in this menu. Vanilla handles selection, slot transfers and charging one input. */
@Mixin(StonecutterMenu.class)
public abstract class StonecutterMixtureMixin extends AbstractContainerMenu {
    @Shadow @Final private Level level;
    @Shadow @Final public Container container;
    @Shadow @Final ResultContainer resultContainer;
    @Shadow Runnable slotUpdateListener;
    @Shadow private ItemStack input;
    @Shadow private List<RecipeHolder<StonecutterRecipe>> recipes;
    @Shadow private void setupRecipeList(Container inventory, ItemStack feed) { throw new AssertionError(); }

    @Unique private MixtureIndex faults$index;
    @Unique private boolean faults$temporary;

    protected StonecutterMixtureMixin() { super(null, 0); }

    // Vanilla compares only the item. Preserve the selection on a count change, never on a new assay.
    @ModifyExpressionValue(method = "slotsChanged", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/item/ItemStack;is(Lnet/minecraft/world/item/Item;)Z"))
    private boolean faults$sameLot(boolean sameItem) {
        return sameItem && ItemStack.isSameItemSameComponents(input, container.getItem(0));
    }

    @Inject(method = "setupRecipeList", at = @At("RETURN"))
    private void faults$offerCuts(Container inventory, ItemStack feed, CallbackInfo ci) {
        resultContainer.setRecipeUsed(null);
        faults$temporary = false;
        faults$index = MaterialPurity.has(feed) ? MixtureIndex.get(level) : null;
        if (faults$index == null || !recipes.isEmpty()) return;
        recipes = faults$index.cuts(feed);
        faults$temporary = !recipes.isEmpty();
    }

    @Inject(method = "setupResultSlot", at = @At("RETURN"))
    private void faults$skipRecipeUnlock(CallbackInfo ci) {
        if (faults$temporary) resultContainer.setRecipeUsed(null);
    }

    @ModifyExpressionValue(method = "quickMoveStack", at = @At(value = "INVOKE",
        target = "Ljava/util/Optional;isPresent()Z", remap = false))
    private boolean faults$shiftInput(boolean nativeRecipe, Player player, int slot) {
        if (nativeRecipe) return true;
        var feed = getSlot(slot).getItem();
        return MaterialPurity.has(feed) && !MixtureIndex.get(level).cuts(feed).isEmpty();
    }

    // A reload or in-place edit can invalidate a preview without firing slotsChanged.
    // Discard the old selection before allowing any result transfer, including hotbar swaps.
    @Unique
    private boolean faults$refresh() {
        var feed = container.getItem(0);
        if (faults$index == null && !MaterialPurity.has(feed)) return false;
        if (faults$index == MixtureIndex.get(level) && ItemStack.isSameItemSameComponents(input, feed)) return false;
        input = feed.copy();
        setupRecipeList(container, feed);
        slotUpdateListener.run();
        return true;
    }

    @Override public void broadcastChanges() {
        faults$refresh();
        super.broadcastChanges();
    }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (slot == StonecutterMenu.RESULT_SLOT && faults$refresh()) return;
        super.clicked(slot, button, type, player);
    }

    @Inject(method = "quickMoveStack", at = @At("HEAD"), cancellable = true)
    private void faults$guardTransfer(Player player, int slot, CallbackInfoReturnable<ItemStack> cir) {
        if (slot != StonecutterMenu.RESULT_SLOT) return;
        if (faults$refresh() || (faults$temporary && !faults$fitsCut(getSlot(slot).getItem()))) {
            cir.setReturnValue(ItemStack.EMPTY);
        }
    }

    // moveItemStackTo reports success even on a partial merge. Vanilla would then
    // debit the whole input and overwrite the untransferred part of the batch.
    @Unique
    private boolean faults$fitsCut(ItemStack output) {
        int remaining = output.getCount();
        for (int i = 37; i >= 2 && remaining > 0; --i) {
            var slot = getSlot(i);
            var stack = slot.getItem();
            if (stack.isEmpty() && slot.mayPlace(output)) return slot.getMaxStackSize(output) >= remaining;
            if (ItemStack.isSameItemSameComponents(stack, output)) {
                remaining -= Math.max(0, slot.getMaxStackSize(stack) - stack.getCount());
            }
        }
        return remaining <= 0;
    }

    @Inject(method = "clickMenuButton", at = @At("HEAD"), cancellable = true)
    private void faults$guardSelection(Player player, int index, CallbackInfoReturnable<Boolean> cir) {
        if (faults$refresh()) cir.setReturnValue(false);
    }
}
