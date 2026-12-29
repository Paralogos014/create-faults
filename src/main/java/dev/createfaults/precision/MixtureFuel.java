package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.neoforged.neoforge.registries.datamaps.builtin.NeoForgeDataMaps;

@EventBusSubscriber(modid = CreateFaults.ID)
public final class MixtureFuel {
    private MixtureFuel() {}

    /** Normal furnace ticks for one marked item. Blast furnaces and smokers halve this themselves. */
    public static int ticks(ItemStack stack) {
        if (!MaterialPurity.has(stack) || MaterialPurity.get(stack) <= 0) return 0;
        boolean block = stack.is(Items.COAL_BLOCK);
        if (!block && !Mixtures.isFeed(stack)) return 0;
        int share = Mixtures.share(stack, Minerals.COAL);
        if (share < Mixtures.MIN_SHARE) return 0;

        // Read the synced fuel data directly. ItemStack.getBurnTime would post the same event again.
        var fuel = BuiltInRegistries.ITEM.wrapAsHolder(block ? Items.COAL_BLOCK : Items.COAL)
            .getData(NeoForgeDataMaps.FURNACE_FUELS);
        return fuel == null ? 0 : (int) ((long) fuel.burnTime() * share * share / 10_000);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void burnTime(FurnaceFuelBurnTimeEvent event) {
        var type = event.getRecipeType();
        // Create trains probe cargo with a null type. Exposing ore there would consume freight.
        if (type != RecipeType.SMELTING && type != RecipeType.BLASTING && type != RecipeType.SMOKING) return;
        var stack = event.getItemStack();
        if (!MaterialPurity.has(stack)) return;
        if (event.getBurnTime() > 0 && !stack.is(Items.COAL) && !stack.is(Items.COAL_BLOCK)) return;
        int duration = ticks(stack);
        if (duration != event.getBurnTime()) event.setBurnTime(duration);
    }
}
