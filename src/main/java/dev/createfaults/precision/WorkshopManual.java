package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class WorkshopManual extends Item {
    public WorkshopManual(Properties properties) { super(properties); }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide) WorkshopPages.open();
        else if (player instanceof ServerPlayer reader) {
            var recipes = level.getRecipeManager().getRecipes().stream()
                .filter(r -> r.id().getNamespace().equals(CreateFaults.ID)
                    && r.value() instanceof net.minecraft.world.item.crafting.CraftingRecipe)
                .toList();
            reader.awardRecipes(recipes);
        }
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }
}
