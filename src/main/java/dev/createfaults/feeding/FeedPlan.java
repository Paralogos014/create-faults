package dev.createfaults.feeding;

import dev.createfaults.bag.BagItem;
import dev.createfaults.bag.Bags;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.BatchPacking;
import dev.createfaults.precision.ByproductIngredient;
import dev.createfaults.precision.GradedIngredient;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import dev.createfaults.precision.MixtureCraft;
import dev.createfaults.precision.MixtureIndex;
import dev.createfaults.precision.Precision;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.GameRules;

import java.util.*;

/** A single real craft. The preview and debit are built from the same nine physical units. */
final class FeedPlan {
    record Options(boolean substitute, boolean steel) {}
    record Source(int inventory, int lot, ItemStack sample, int count) {}
    record Need(int position, Ingredient ingredient, int recipeSlot) {}
    record Unit(Source source, int ordinal) {}
    record Choice(int cost, int grade, Source source) {}
    private record Edit(ItemStack before, ItemStack after) {}

    final RecipeHolder<CraftingRecipe> actual;
    final List<ItemStack> grid;
    final ItemStack result;
    final int minimum;
    private final Map<Integer, Edit> edits;

    private FeedPlan(RecipeHolder<CraftingRecipe> actual, List<ItemStack> grid, ItemStack result,
                     int minimum, Map<Integer, Edit> edits) {
        this.actual = actual;
        this.grid = List.copyOf(grid);
        this.result = result;
        this.minimum = minimum;
        this.edits = edits;
    }

    static boolean eligible(Recipe<?> recipe) {
        if (recipe.getClass() != ShapedRecipe.class && recipe.getClass() != ShapelessRecipe.class) return false;
        if (!recipe.canCraftInDimensions(3, 3) || recipe.getIngredients().isEmpty()
            || recipe.getIngredients().size() > 9) return false;
        for (var ingredient : recipe.getIngredients()) {
            if (!ingredient.isSimple() && !(ingredient.getCustomIngredient() instanceof GradedIngredient)
                && !(ingredient.getCustomIngredient() instanceof ByproductIngredient)) return false;
        }
        return true;
    }

    static boolean byproduct(Recipe<?> recipe) {
        for (var ingredient : recipe.getIngredients())
            if (ingredient.getCustomIngredient() instanceof ByproductIngredient) return true;
        return false;
    }

    static boolean hasBag(Inventory inventory) {
        if (Bags.isBag(inventory.getItem(Inventory.SLOT_OFFHAND))) return true;
        for (var stack : inventory.items) if (Bags.isBag(stack)) return true;
        return false;
    }

    private static List<Source> stock(Inventory inventory, Options options) {
        List<Source> stock = new ArrayList<>();
        for (int i = 0; i <= Inventory.INVENTORY_SIZE; i++) {
            int slot = i == Inventory.INVENTORY_SIZE ? Inventory.SLOT_OFFHAND : i;
            var stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            if (Bags.isBag(stack)) {
                for (var lot : Bags.lots(stack)) {
                    if (!lot.locked() && (options.steel || !Metallurgy.isSteel(lot.stack())))
                        stock.add(new Source(slot, lot.index(), lot.stack(), lot.count()));
                }
            } else if (slot != Inventory.SLOT_OFFHAND && !(stack.getItem() instanceof BagItem)
                    && (options.steel || !Metallurgy.isSteel(stack))) {
                stock.add(new Source(slot, -1, stack.copyWithCount(1), stack.getCount()));
            }
        }
        return stock;
    }

    static FeedPlan resolve(ServerPlayer player, ResourceLocation id, Options options) {
        var level = player.serverLevel();
        var manager = level.getRecipeManager();
        var recipe = manager.byKey(id).map(RecipeHolder::value).orElse(null);
        if (recipe == null || !eligible(recipe) || !options.substitute && byproduct(recipe)
            || level.getGameRules().getBoolean(GameRules.RULE_LIMITED_CRAFTING)
                && !player.getRecipeBook().contains(id)) return null;
        var inventory = player.getInventory();
        if (!hasBag(inventory)) return null;
        var ingredients = recipe.getIngredients();
        int width = recipe instanceof ShapedRecipe shape ? shape.getWidth() : 3;
        if (width <= 0 || width > 3 || ingredients.size() > width * 3) return null;
        var needs = new ArrayList<Need>();
        for (int i = 0; i < ingredients.size(); i++) {
            if (!ingredients.get(i).isEmpty()) needs.add(new Need(i / width * 3 + i % width, ingredients.get(i), i));
        }
        if (needs.isEmpty()) return null;
        var index = options.substitute ? MixtureIndex.get(level) : null;
        var stock = stock(inventory, options);
        var selected = choose(id, needs, stock, index);
        if (selected == null) return null;
        if (needs.size() == 9 && BatchPacking.conflicts(recipe.getResultItem(level.registryAccess()),
            Arrays.stream(selected).map(choice -> choice.source.sample).toList())) {
            selected = homogeneous(needs, stock);
            if (selected == null) return null;
        }
        int minimum = 101;
        var grid = new ArrayList<>(Collections.nCopies(9, ItemStack.EMPTY));
        var usage = new HashMap<Source, Integer>();
        for (int i = 0; i < selected.length; i++) {
            Choice choice = selected[i];
            minimum = Math.min(minimum, choice.grade);
            usage.merge(choice.source, 1, Integer::sum);
            grid.set(needs.get(i).position, choice.source.sample.copy());
        }
        // Validate the whole grid against native and automatic recipes, never just the output item.
        var input = CraftingInput.of(3, 3, grid.stream().map(ItemStack::copy).toList());
        var recipes = manager.getRecipesFor(RecipeType.CRAFTING, input, level);
        if (recipes.size() != 1) return null;
        var actual = recipes.getFirst();
        if (!actual.id().equals(id) && !(options.substitute && actual.value() instanceof MixtureCraft fallback
            && fallback.fromRecipe(id))) return null;
        var output = MachineItems.craft(actual.value().assemble(input, level.registryAccess()), input);
        if (output.isEmpty() || !output.isItemEnabled(level.enabledFeatures())
            || output.getCount() > output.getMaxStackSize()) return null;
        var edits = debitCopies(inventory, usage);
        return edits == null ? null : new FeedPlan(actual, grid, output, minimum, edits);
    }

    // A storage block must unpack into the same nine units. Equal components may span bags.
    private static Choice[] homogeneous(List<Need> needs, List<Source> stock) {
        record Key(net.minecraft.world.item.Item item, net.minecraft.core.component.DataComponentMap components) {}
        var groups = new HashMap<Key, List<Source>>();
        Choice[] best = null;
        int lowest = Integer.MAX_VALUE;
        for (var source : stock) {
            var item = source.sample;
            int grade = MaterialPurity.get(item);
            int cost = grade * 1001 + Math.max(0, Precision.of(item));
            if (cost >= lowest || !needs.getFirst().ingredient.test(item)) continue;
            var sources = groups.computeIfAbsent(new Key(item.getItem(),item.getComponents()), k -> new ArrayList<>());
            sources.add(source);
            int remaining = 9;
            for (var s : sources) if ((remaining -= s.count) <= 0) break;
            if (remaining > 0 || needs.stream().anyMatch(n -> !n.ingredient.test(item))) continue;
            lowest = cost;
            best = new Choice[9];
            int i = 0;
            for (var s : sources) for (int j = 0; j < s.count && i < 9; j++) best[i++] = new Choice(cost, grade, s);
        }
        return best;
    }

    // At most nine slots compete for stock. A slot never needs its tenth-best unit: at least one
    // of the nine better ones must remain available. Keep ties in inventory and batch order.
    private static Choice[] choose(ResourceLocation id, List<Need> needs, List<Source> stock, MixtureIndex index) {
        int n = needs.size();
        var units = new LinkedHashMap<Unit, Choice[]>();
        var identical = new IdentityHashMap<Ingredient, Integer>();
        for (int row = 0; row < n; row++) {
            var need = needs.get(row);
            // Repeated shape symbols point to the same ingredient and indexed material role.
            // Reuse just this request's ranked candidates. Each physical unit is still spent once.
            Integer previous = identical.putIfAbsent(need.ingredient, row);
            if (previous != null) {
                for (var column : units.values()) column[row] = column[previous];
                continue;
            }
            var best = new ArrayList<Choice>(n + 1);
            for (var source : stock) {
                var item = source.sample;
                boolean alternate = !need.ingredient.test(item);
                int grade;
                if (alternate) {
                    if (index == null) continue;
                    grade = index.substituteShare(id, need.recipeSlot, item);
                    if (grade <= 0) continue;
                } else if (need.ingredient.getCustomIngredient() instanceof ByproductIngredient by) {
                    if (index == null) continue;
                    grade = MaterialPurity.share(item, by.mineral());
                } else grade = MaterialPurity.supports(item) ? MaterialPurity.get(item) : 101;
                // One substitution outweighs the entire grid's quality range.
                int cost = (alternate ? 1_000_000 : 0) + grade * 1001 + Math.max(0, Precision.of(item));
                int place = 0;
                while (place < best.size() && best.get(place).cost <= cost) place++;
                if (place >= n) continue;
                best.add(place, new Choice(cost, grade, source));
                if (best.size() > n) best.removeLast();
            }
            int count = 0;
            for (var choice : best) {
                for (int u = 0; u < choice.source.count && count < n; u++, count++) {
                    units.computeIfAbsent(new Unit(choice.source, u), k -> new Choice[n])[row] = choice;
                }
                if (count == n) break;
            }
            if (count == 0) return null;
        }
        // Each column is one distinct physical unit. Descending masks prevent spending it twice.
        // Bounds: 81 columns x 512 masks, independent of stack size and ingredient permutations.
        var columns = new ArrayList<>(units.values());
        int end = (1 << n) - 1;
        var costs = new int[end + 1];
        var path = new byte[columns.size()][end + 1];
        Arrays.fill(costs, 1, costs.length, Integer.MAX_VALUE);
        for (int c = 0; c < columns.size(); c++) {
            var column = columns.get(c);
            for (int used = end - 1; used >= 0; used--) {
                if (costs[used] == Integer.MAX_VALUE) continue;
                for (int slots = end ^ used; slots != 0; slots &= slots - 1) {
                    int row = Integer.numberOfTrailingZeros(slots);
                    var choice = column[row];
                    if (choice == null) continue;
                    int next = used | (1 << row);
                    int candidate = costs[used] + choice.cost;
                    if (candidate >= costs[next]) continue;
                    costs[next] = candidate;
                    path[c][next] = (byte)(row + 1);
                }
            }
        }
        if (costs[end] == Integer.MAX_VALUE) return null;
        Choice[] selected = new Choice[n];
        for (int c = columns.size() - 1; c >= 0 && end != 0; c--) {
            int row = path[c][end] - 1;
            if (row < 0) continue;
            selected[row] = columns.get(c)[row];
            end ^= 1 << row;
        }
        return selected;
    }

    private static Map<Integer, Edit> debitCopies(Inventory inventory, Map<Source, Integer> usage) {
        var edits = new HashMap<Integer, Edit>();
        // Emptying a batch shifts higher indices, so work backwards within each bag.
        var ordered = new ArrayList<>(usage.keySet());
        ordered.sort(Comparator.comparingInt(Source::lot).reversed());
        for (var source : ordered) {
            var edit = edits.computeIfAbsent(source.inventory, slot -> {
                var original = inventory.getItem(slot);
                return new Edit(original.copy(), original.copy());
            });
            int count = usage.get(source);
            var moved = source.lot < 0 ? edit.after.split(count)
                : Bags.extract(edit.after, source.lot, count, false);
            if (moved.getCount() != count || !ItemStack.isSameItemSameComponents(moved, source.sample)) return null;
        }
        return edits;
    }

    boolean commit(ServerPlayer player, CraftingMenu menu) {
        var inventory = player.getInventory();
        for (var e : edits.entrySet()) {
            if (!ItemStack.matches(inventory.getItem(e.getKey()), e.getValue().before)) return false;
        }
        for (int i = 0; i < grid.size(); i++) {
            var slot = menu.getSlot(i + 1);
            if (slot.hasItem() || !grid.get(i).isEmpty() && !slot.mayPlace(grid.get(i))) return false;
        }
        // Defer result calculation while placing the grid. Never manufacture output or click a slot.
        boolean success = false;
        try {
            menu.beginPlacingRecipe();
            edits.forEach((slot, edit) -> inventory.setItem(slot, edit.after));
            for (int i = 0; i < grid.size(); i++) {
                if (!grid.get(i).isEmpty()) menu.getSlot(i + 1).set(grid.get(i));
            }
            menu.finishPlacingRecipe(actual);
            success = ItemStack.matches(menu.getSlot(0).getItem(), result);
            return success;
        } finally {
            if (!success) {
                menu.beginPlacingRecipe();
                menu.clearCraftingContent();
                edits.forEach((slot, edit) -> inventory.setItem(slot, edit.before));
                menu.finishPlacingRecipe(null);
            }
            inventory.setChanged();
            menu.broadcastChanges();
            if (edits.containsKey(Inventory.SLOT_OFFHAND)) {
                player.connection.send(new ClientboundContainerSetSlotPacket(
                    ClientboundContainerSetSlotPacket.PLAYER_INVENTORY, 0, Inventory.SLOT_OFFHAND,
                    inventory.getItem(Inventory.SLOT_OFFHAND)));
            }
        }
    }
}
