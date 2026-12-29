package dev.createfaults.precision;

import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingInput;
import com.simibubi.create.content.kinetics.millstone.MillingRecipe;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import com.simibubi.create.content.processing.recipe.ProcessingRecipe;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import dev.createfaults.precision.MixtureRoute.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** One lazily built index per recipe manager, discarded on replacement. No global world or inventory cache. */
public final class MixtureIndex {
    public interface Owner {
        MixtureIndex faults$current();
        Object faults$generation();
        void faults$install(MixtureIndex index);
    }

    public static MixtureIndex get(Level level) {
        return get(level.getRecipeManager(), level);
    }

    public static MixtureIndex get(RecipeManager manager, Level level) {
        var owner = (Owner)manager;
        var index = owner.faults$current();
        if (index != null) return index;
        synchronized (manager) {
            index = owner.faults$current();
            if (index == null) {
                index = new MixtureIndex(manager, level);
                owner.faults$install(index);
            }
            return index;
        }
    }

    public static void invalidate(RecipeManager manager) {
        synchronized (manager) {
            var owner = (Owner)manager;
            var index = owner.faults$current();
            if (index != null) index.valid = false;
            owner.faults$install(null);
        }
    }

    private record Key(int count, Role role) {}
    private record Operation(RecipeType<?> type, ResourceLocation mineral) {}
    private record Template(ResourceLocation id, int duration, ItemStack output) {}
    public record Process(ResourceLocation id, ResourceLocation mineral, int share, int duration, ItemStack output) {}
    private final Map<Key, List<MixtureRoute>> crafts = new HashMap<>();
    private final Map<ResourceLocation, MixtureRoute> craftTemplates = new HashMap<>();
    private final Map<Operation, List<Template>> operations = new HashMap<>();
    private volatile Collection<RecipeHolder<?>> nativeSource;
    private final Map<Integer, List<RecipeHolder<?>>> layouts = new ConcurrentHashMap<>();
    private final MixtureCraft policy;
    private final Map<ResourceLocation,String> decisions = new HashMap<>();
    private volatile boolean valid = true;

    public boolean valid() { return valid; }
    public Map<ResourceLocation,String> decisions() { return Collections.unmodifiableMap(decisions); }

    private MixtureIndex(RecipeManager manager, Level level) {
        long start = System.nanoTime();
        policy = manager.byKey(MixtureCraft.ID).map(RecipeHolder::value)
            .filter(MixtureCraft.class::isInstance).map(MixtureCraft.class::cast).orElse(null);
        if (policy == null) return;

        var recipes = manager.getRecipes();
        var safety = new MixtureSafety(recipes, level.registryAccess());
        var pinned = Mixtures.extensions();
        var excluded = Set.copyOf(policy.excluded);
        Map<String,Integer> totals = new TreeMap<>();
        for (var holder : recipes) {
            var id = holder.id();
            var r = holder.value();
            if (id.getNamespace().equals(CreateFaults.ID)) continue;
            boolean vanilla = id.getNamespace().equals("minecraft");
            var expected = vanilla && MixtureCraft.VANILLA.contains(id.getPath()) ? id : pinned.get(id);
            if (expected == null && (vanilla || !policy.automatic)) continue;
            var kind = r.getClass();
            boolean craft = kind == ShapedRecipe.class || kind == ShapelessRecipe.class;
            if (!craft && kind != StonecutterRecipe.class && kind != MillingRecipe.class && kind != PressingRecipe.class
                && kind != SmeltingRecipe.class && kind != BlastingRecipe.class) continue;
            String decision;
            if (excluded.contains(id)) decision = "excluded";
            else if (AllRecipeTypes.shouldIgnoreInAutomation(holder)) decision = "manual_only";
            else if (expected != null && (!craft || !vanilla && kind != ShapedRecipe.class
                || !expected.equals(BuiltInRegistries.ITEM.getKey(r.getResultItem(level.registryAccess()).getItem()))))
                decision = "changed_recipe";
            else if (craft) decision = addCraft(holder, level, safety, vanilla, expected != null);
            else decision = addOperation(holder, level, safety);
            decisions.put(id, decision);
            totals.merge(decision, 1, Integer::sum);
        }
        for (var list : operations.values()) list.sort(Comparator.comparing(Template::id));
        CreateFaults.LOGGER.info("Mixture index side={} automatic={} recipes={} ms={} counts={}",
            level.isClientSide ? "client" : "server", policy.automatic, recipes.size(),
            (System.nanoTime() - start) / 1_000_000, totals);
    }

    private String addCraft(RecipeHolder<?> holder, Level level, MixtureSafety safety, boolean vanilla, boolean reviewed) {
        var r = holder.value();
        var ingredients = r.getIngredients();
        int width = r instanceof ShapedRecipe shape ? shape.getWidth() : 0;
        if (ingredients.isEmpty() || ingredients.size() > 9 || width > 3
            || width != 0 && ingredients.size() / width > 3) return "grid_size";
        var roles = new HashSet<Role>();
        int count = 0;
        var cells = new Cell[ingredients.size()];
        for (int i = 0; i < cells.length; i++) {
            Ingredient slot = ingredients.get(i);
            if (!slot.isEmpty()) {
                count++;
                if (!slot.isSimple() || slot.getItems().length == 0) return "complex_ingredient";
                if (!reviewed) for (var stack : slot.getItems()) {
                    if (stack.hasCraftingRemainingItem()) return "remainder";
                }
            }
            var role = Role.of(slot, vanilla);
            if (role != null) roles.add(role);
            cells[i] = new Cell(slot, role);
        }
        if (roles.isEmpty()) return "no_role";
        // One-piece conversions belong in typed processing. Do not unlock packing or single-item swaps.
        if (!reviewed && (count < 2 || Arrays.stream(cells).allMatch(c -> c.ingredient().isEmpty()
            || c.role() != null && roles.size() == 1))) return "conversion";
        var output = r.getResultItem(level.registryAccess());
        if (!MixtureSafety.plain(output) || !output.isItemEnabled(level.enabledFeatures())
            || MaterialPurity.supports(output)) return "protected_output";
        if (vanilla ? safety.recoverable(output) : !safety.safeOutput(output)) return "protected_or_recoverable";
        var route = new MixtureRoute(holder.id(), width, cells, output.copy(), reviewed);
        craftTemplates.put(holder.id(), route);
        for (var role : roles) crafts.computeIfAbsent(new Key(count, role), k -> new ArrayList<>()).add(route);
        return reviewed ? "reviewed" : width == 0 ? "auto_shapeless" : "auto_shaped";
    }

    private String addOperation(RecipeHolder<?> holder, Level level, MixtureSafety safety) {
        var recipe = holder.value();
        var ingredients = recipe.getIngredients();
        if (ingredients.size() != 1) return "complex_ingredient";
        var role = Role.of(ingredients.getFirst(), false);
        if (role == null || role.form() != Minerals.Form.UNIT) return "no_role";
        int duration = 0;
        var output = recipe.getResultItem(level.registryAccess());
        if (recipe instanceof ProcessingRecipe<?,?> processing) {
            var rolls = processing.getRollableResults();
            if (!processing.getFluidIngredients().isEmpty() || !processing.getFluidResults().isEmpty()
                || rolls.isEmpty() || rolls.getFirst().getChance() != 1
                || rolls.stream().skip(1).anyMatch(r -> !(r.getChance() < 1))) return "complex_output";
            duration = processing.getProcessingDuration();
            output = rolls.getFirst().getStack();
        }
        if (!MixtureSafety.plain(output) || !output.isItemEnabled(level.enabledFeatures())) return "protected_output";
        String kind;
        if (recipe instanceof PressingRecipe press) {
            if (safety.recoverable(output)) return "protected_or_recoverable";
            if (press.getRollableResults().size() != 1 || output.getCount() != 1
                || Minerals.form(output) != Minerals.Form.PLATE
                || !role.mineral().equals(Minerals.family(output.getItem()))) return "not_a_plate";
            kind = "press";
        } else {
            if (!safety.safeOutput(output)) return "protected_or_recoverable";
            if (recipe instanceof AbstractCookingRecipe cooking) {
                duration = cooking.getCookingTime();
                if (duration <= 0 || duration > Short.MAX_VALUE) return "invalid_duration";
                kind = cooking instanceof SmeltingRecipe ? "smelt" : "blast";
            } else kind = recipe instanceof MillingRecipe ? "mill" : "cut";
        }
        operations.computeIfAbsent(new Operation(recipe.getType(), role.mineral()), k -> new ArrayList<>())
            .add(new Template(holder.id(), duration, output.copy()));
        return kind;
    }

    public static boolean marked(CraftingInput grid) {
        if (grid.isEmpty() || grid.width() > 3 || grid.height() > 3 || grid.size() > 9) return false;
        for (int i = 0; i < grid.size(); i++)
            if (MaterialPurity.hasTraces(grid.getItem(i))) return true;
        return false;
    }

    /** Up to 36 layouts for 1..3 by 1..3 grids. Never cache a match, an inventory or an assay.
     * Unrecognized recipes can decide from world state, counts, or components on every query. */
    public Collection<RecipeHolder<?>> nativeCandidates(Collection<RecipeHolder<?>> source, CraftingInput grid) {
        if (!valid || policy == null || !(source instanceof com.google.common.collect.ImmutableList<?>)) return source;
        if (nativeSource == null) {
            synchronized (this) {
                if (nativeSource == null) nativeSource = source;
            }
        }
        if (source != nativeSource) return source;
        int w = grid.width(), h = grid.height(), count = grid.ingredientCount();
        if (w < 1 || h < 1 || w > 3 || h > 3 || count < 1 || count > w*h) return source;
        int key = (w * 4 + h) * 10 + count;
        var cached = layouts.get(key);
        if (cached != null) return cached;
        return layouts.computeIfAbsent(key, ignored -> {
            var candidates = new ArrayList<RecipeHolder<?>>();
            for (var holder : source) {
                var recipe = holder.value();
                if (recipe.getClass() == ShapedRecipe.class) {
                    var shape = (ShapedRecipe) recipe;
                    if (shape.getWidth() != w || shape.getHeight() != h) continue;
                    int occupied = 0;
                    for (var slot : shape.getIngredients()) if (!slot.isEmpty()) occupied++;
                    if (occupied != count) continue;
                } else if (recipe.getClass() == ShapelessRecipe.class && recipe.getIngredients().size() != count)
                    continue;
                candidates.add(holder);
            }
            return List.copyOf(candidates);
        });
    }

    /** For workbench suggestions only. Full grid matching still decides conflicts and output. */
    public int substituteShare(ResourceLocation recipe, int slot, ItemStack stack) {
        var route = craftTemplates.get(recipe);
        if (!valid || route == null || slot < 0 || slot >= route.cells().length) return 0;
        var cell = route.cells()[slot];
        if (cell.role() == null || !MaterialPurity.hasTraces(stack)) return 0;
        var feed = Feed.of(stack);
        if (feed == null) return 0;
        int share = cell.points(feed);
        return share == 100 ? 0 : share;
    }

    public static RecipeHolder<CraftingRecipe> craft(RecipeManager manager, Level level, CraftingInput grid) {
        if (!marked(grid)) return null;
        if (grid instanceof MechanicalCraftingInput mechanical
            && AllRecipeTypes.MECHANICAL_CRAFTING.find(mechanical, level).isPresent()) return null;
        return get(manager, level).select(grid);
    }

    private RecipeHolder<CraftingRecipe> select(CraftingInput grid) {
        var feeds = new Feed[grid.size()];
        List<MixtureRoute> first = null;
        Set<MixtureRoute> combined = null;
        for (int i = 0; i < feeds.length; i++) {
            var feed = Feed.of(grid.getItem(i));
            if (feed == null) return null;
            feeds[i] = feed;
            for (var entry : feed.traces().entrySet()) {
                if (entry.getValue() < Mixtures.MIN_SHARE) continue;
                var routes = crafts.get(new Key(grid.ingredientCount(), new Role(feed.form(), entry.getKey())));
                if (routes == null || first == routes) continue;
                if (first == null) first = routes;
                else {
                    if (combined == null) {
                        combined = Collections.newSetFromMap(new IdentityHashMap<>());
                        combined.addAll(first);
                    }
                    combined.addAll(routes);
                }
            }
        }
        if (first == null) return null;
        Collection<MixtureRoute> candidates = combined != null ? combined : first;
        MixtureRoute chosen = null;
        boolean conflict = false;
        int share = 0;
        for (var route : candidates) {
            if (chosen != null && chosen.reviewed() && !route.reviewed()) continue;
            int points = route.match(grid, feeds);
            if (points <= 0 || points >= 100) continue;
            if (chosen != null && route.reviewed() == chosen.reviewed()) {
                if (chosen.reviewed()) return null;
                conflict = true;
                continue;
            }
            chosen = route;
            share = points;
            conflict = false;
        }
        return chosen == null || conflict ? null : new RecipeHolder<>(MixtureCraft.ID,
            new MixtureCraft(this, policy, grid, chosen.id(), chosen.result(), share));
    }

    public Process process(RecipeType<?> type, ItemStack input) {
        if (!valid || !MaterialPurity.hasTraces(input)) return null;
        return process(type, Feed.of(input));
    }

    Process process(RecipeType<?> type, Feed feed) {
        if (!valid || feed == null || feed.form() != Minerals.Form.UNIT) return null;
        Process result = null;
        for (var entry : feed.traces().entrySet()) {
            int points = entry.getValue();
            if (points < Mixtures.MIN_SHARE) continue;
            var options = operations.get(new Operation(type, entry.getKey()));
            if (options == null) continue;
            if (options.size() != 1 || result != null) return null;
            var recipe = options.getFirst();
            result = new Process(recipe.id, entry.getKey(), points, recipe.duration, recipe.output.copy());
        }
        return result;
    }

    public List<RecipeHolder<StonecutterRecipe>> cuts(ItemStack input) {
        var results = new ArrayList<RecipeHolder<StonecutterRecipe>>();
        var feed = Feed.of(input);
        if (!valid || feed == null || feed.form() != Minerals.Form.UNIT) return results;
        for (var entry : feed.traces().entrySet()) {
            int points = entry.getValue();
            if (points < Mixtures.MIN_SHARE) continue;
            var options = operations.get(new Operation(RecipeType.STONECUTTING, entry.getKey()));
            if (options == null) continue;
            for (var option : options) {
                var id = ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "auto/cut/"
                    + option.id.getNamespace() + "/" + option.id.getPath());
                results.add(new RecipeHolder<>(id, new Cut(input, MixtureCraft.reduced(option.output, points))));
            }
        }
        results.sort(Comparator.comparing(RecipeHolder::id));
        return results;
    }

    private final class Cut extends StonecutterRecipe {
        Cut(ItemStack feed, ItemStack output) {
            super("", DataComponentIngredient.of(true, feed.copyWithCount(1)), output);
        }
        @Override public boolean matches(SingleRecipeInput input, Level level) {
            return valid && MixtureIndex.get(level) == MixtureIndex.this && super.matches(input, level);
        }
        @Override public ItemStack assemble(SingleRecipeInput input, net.minecraft.core.HolderLookup.Provider registry) {
            return valid && ingredient.test(input.item()) ? result.copy() : ItemStack.EMPTY;
        }
        @Override public boolean isSpecial() { return true; }
    }
}
