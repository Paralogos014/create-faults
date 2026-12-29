package dev.createfaults.precision;

import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.kinetics.millstone.MillingRecipe;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import com.simibubi.create.content.processing.recipe.ProcessingOutput;
import com.simibubi.create.content.processing.recipe.ProcessingRecipeParams;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;

import java.lang.ref.WeakReference;
import java.util.HashMap;

/** Transient Create recipes. Never add a batch to the manager's global recipe collection. */
public final class MixtureProcessing {
    private MixtureProcessing() {}

    /** Called only after the normal recipe lookup has failed. */
    public static RecipeHolder<?> fallback(Level level, RecipeType<?> type, RecipeInput input) {
        boolean pressing = type == AllRecipeTypes.PRESSING.getType();
        if (!pressing && type != AllRecipeTypes.MILLING.getType()) return null;
        if (pressing && !(input instanceof SingleRecipeInput)) return null;
        var feed = first(input);
        if (feed.isEmpty()) return null;
        var stock = MixtureRoute.Feed.of(feed);
        if (stock == null || stock.form() != Minerals.Form.UNIT || stock.traces().isEmpty()) return null;
        var index = MixtureIndex.get(level);
        var route = index.process(type, stock);
        if (route == null || route.share() < Mixtures.MIN_SHARE || route.output().isEmpty()) return null;

        var product = route.output(); // process already returns a fresh stack
        if (pressing) {
            var traces = new HashMap<>(stock.traces());
            if (!Integer.valueOf(route.share()).equals(traces.remove(route.mineral()))) return null;
            traces.put(Minerals.family(feed.getItem()), MaterialPurity.get(feed));
            MaterialPurity.set(product, route.share(), traces);
        } else product = MixtureCraft.reduced(product, route.share());
        var batch = new Batch(new WeakReference<>(index), feed.copyWithCount(1));
        var params = new Params(batch, product, route.duration());
        var id = ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, (pressing ? "auto/pressing/" : "auto/milling/")
            + route.id().getNamespace() + "/" + route.id().getPath());
        return pressing ? new RecipeHolder<>(id, new Press(params, batch))
            : new RecipeHolder<>(id, new Mill(params, batch));
    }

    // The crushing wheel's milling fallback wraps 32 slots, including its empty output slots.
    private static ItemStack first(RecipeInput input) {
        if (input.size() == 0 || input.size() > 32) return ItemStack.EMPTY;
        var stack = input.getItem(0);
        if (!MaterialPurity.hasTraces(stack)) return ItemStack.EMPTY;
        for (int i = 1; i < input.size(); i++) if (!input.getItem(i).isEmpty()) return ItemStack.EMPTY;
        return stack;
    }

    public static boolean isSubstitute(Object recipe) {
        return recipe instanceof Press || recipe instanceof Mill;
    }

    /** Score the selected metal, not the carrier. This single-unit copy is only used by MachineItems. */
    public static ItemStack precisionFeed(Recipe<?> recipe, ItemStack input) {
        if (!(recipe instanceof Press press)) return input.copyWithCount(1);
        var sample = press.getRollableResults().getFirst().getStack();
        int precision = Precision.of(input);
        if (precision >= 0) AlloyPacking.write(sample, precision);
        return sample;
    }

    // A dormant millstone can retain its last recipe across many data pack reloads.
    private record Batch(WeakReference<MixtureIndex> index, ItemStack feed) {
        boolean matches(RecipeInput input, Level level) {
            var current = first(input);
            return !current.isEmpty() && ItemStack.isSameItemSameComponents(feed, current)
                && MixtureIndex.get(level) == index.get();
        }
    }

    private static final class Params extends ProcessingRecipeParams {
        Params(Batch batch, ItemStack product, int duration) {
            ingredients.add(DataComponentIngredient.of(true, batch.feed()));
            results.add(new ProcessingOutput(product, 1));
            processingDuration = duration;
        }
    }

    private static final class Press extends PressingRecipe {
        private final Batch batch;
        Press(Params params, Batch batch) { super(params); this.batch = batch; }
        @Override public boolean matches(SingleRecipeInput input, Level level) { return batch.matches(input, level); }
    }

    private static final class Mill extends MillingRecipe {
        private final Batch batch;
        Mill(Params params, Batch batch) { super(params); this.batch = batch; }
        @Override public boolean matches(RecipeInput input, Level level) { return batch.matches(input, level); }
    }
}
