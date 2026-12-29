package dev.createfaults.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureCraft;
import dev.createfaults.precision.MixtureIndex;
import dev.createfaults.precision.StockEffects;
import io.netty.buffer.Unpooled;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.GOLD;
import static dev.createfaults.api.Minerals.IRON;
import static dev.createfaults.api.Minerals.REDSTONE;
import static dev.createfaults.api.Minerals.ZINC;
import static net.minecraft.world.item.ItemStack.EMPTY;

/** Stock Create recipes and an independent data namespace. Nothing here calls allowCraft. */
@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class AutoCraftGameTests {
    private static final String FIXTURE = "mixture_fixture:";

    private static ItemStack item(String id) {
        var type = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        if (type == Items.AIR) throw new IllegalArgumentException("Missing test item " + id);
        return new ItemStack(type);
    }

    private static ItemStack sherd(String motif) {
        return item(motif + "_pottery_sherd");
    }

    private static ItemStack lot(String id, ResourceLocation trace, int share) {
        return MaterialPurity.set(item(id), 100 - share, Map.of(trace, share));
    }

    private static CraftingInput grid(int width, ItemStack... items) {
        return CraftingInput.of(width, items.length / width, List.of(items));
    }

    private static void nativeOnly(GameTestHelper h, String id, CraftingInput grid) {
        var level = h.getLevel();
        var found = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(found.size() == 1 && found.getFirst().id().equals(ResourceLocation.parse(id)),
            "Expected only " + id + ", got " + found.stream().map(r -> r.id().toString()).toList());
    }

    private static ItemStack alternate(GameTestHelper h, CraftingInput grid, String expected, int count) {
        var level = h.getLevel();
        var initial = grid.items().stream().map(ItemStack::copy).toList();
        var recipes = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(recipes.size() == 1 && recipes.getFirst().value() instanceof MixtureCraft,
            "No unique automatic route for " + expected + " using " + initial + ": " + recipes);
        var recipe = recipes.getFirst().value();
        var output = recipe.assemble(grid, level.registryAccess());
        h.assertTrue(output.is(item(expected).getItem()) && output.getCount() == count,
            "Wrong yield for " + expected + " from " + initial + ": " + output);
        h.assertTrue(recipe.getRemainingItems(grid).stream().allMatch(ItemStack::isEmpty),
            "An automatic route returned a consumed mineral");
        for (int i = 0; i < initial.size(); i++)
            h.assertTrue(ItemStack.matches(initial.get(i), grid.getItem(i)), "Matching mutated input " + i);
        return output;
    }

    private static void reject(GameTestHelper h, CraftingInput grid, String reason) {
        var level = h.getLevel();
        var found = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(found.isEmpty(), reason + " matched " + found.map(r -> r.id().toString()).orElse("nothing"));
    }

    private static CraftingInput bracket(ItemStack left, ItemStack right) {
        return grid(3, item("iron_nugget"), item("iron_nugget"), item("iron_nugget"),
            left, item("create:andesite_alloy"), right);
    }

    private static CraftingInput contact(ItemStack plate, ItemStack dust) {
        return grid(3, EMPTY, plate, EMPTY, item("cobblestone"), dust, item("cobblestone"),
            item("cobblestone"), item("cobblestone"), item("cobblestone"));
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void discoversCreateUnitsPlatesAndShapelessRecipesWithoutRegistration(GameTestHelper h) {
        var registered = Mixtures.extensions();
        for (var id : List.of("create:crafting/kinetics/metal_bracket", "create:crafting/logistics/redstone_contact",
            "create:crafting/kinetics/rose_quartz_lamp", FIXTURE + "nine"))
            h.assertTrue(!registered.containsKey(ResourceLocation.parse(id)), "Unexpected opt-in for " + id);
        var half = lot("coal", IRON, 50);
        var iron = item("iron_ingot");
        nativeOnly(h, "create:crafting/kinetics/metal_bracket", bracket(iron, iron.copy()));
        alternate(h, bracket(half, half.copy()), "create:metal_bracket", 2);
        alternate(h, bracket(half, lot("coal", IRON, 10)), "create:metal_bracket", 1);
        alternate(h, bracket(iron, half), "create:metal_bracket", 2);
        reject(h, bracket(half, lot("coal", IRON, 9)), "One under-grade unit");
        reject(h, bracket(half, item("coal")), "Unmarked filler");
        reject(h, bracket(half, lot("create:copper_sheet", IRON, 50)), "Plate supplied an ingot");
        var plate = lot("create:copper_sheet", IRON, 30);
        var dust = lot("iron_ingot", REDSTONE, 30);
        var withPlate = contact(plate, item("redstone"));
        var withDust = contact(item("create:iron_sheet"), dust);
        nativeOnly(h, "create:crafting/logistics/redstone_contact", contact(item("create:iron_sheet"), item("redstone")));
        // Sable turns the contact into an entity block. Its native recipe must remain the only route.
        if (BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:redstone_contact")) instanceof EntityBlock) {
            reject(h, withPlate, "Unknown contact block entity built from a substitute plate");
            reject(h, withDust, "Unknown contact block entity built from substitute redstone");
        } else {
            alternate(h, withPlate, "create:redstone_contact", 1);
            alternate(h, withDust, "create:redstone_contact", 1);
        }
        reject(h, contact(half, item("redstone")), "Unit supplied a plate");
        alternate(h, grid(2, item("create:zinc_ingot"), EMPTY, dust, item("create:polished_rose_quartz")),
            "create:rose_quartz_lamp", 1);
        h.succeed();
    }

    // The first lot can satisfy either target. It must go to redstone to leave four iron units.
    private static CraftingInput nine(int redstoneShare) {
        var flexible = MaterialPurity.set(item("coal"), 50 - redstoneShare, Map.of(IRON, 50, REDSTONE, redstoneShare));
        var iron = lot("coal", IRON, 50);
        var dust = lot("coal", REDSTONE, 40);
        return grid(3, flexible, dust, iron, dust.copy(), sherd("guster"), iron.copy(), iron.copy(), dust.copy(), iron.copy());
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void nineSlotAssignmentRechecksEveryShareAndConsumesDistinctCells(GameTestHelper h) {
        for (int share : List.of(30, 10, 39, 20)) {
            var grid = nine(share);
            var expected = alternate(h, grid, "flow_pottery_sherd", share / 10);
            var selected = CrafterBlock.getPotentialResults(h.getLevel(), grid).orElseThrow().value();
            h.assertTrue(ItemStack.matches(expected, selected.assemble(grid, h.getLevel().registryAccess())),
                "Automatic crafter reused the previous grade");
        }
        reject(h, nine(9), "Only three of the four redstone units were present");
        h.assertTrue(CrafterBlock.getPotentialResults(h.getLevel(), nine(9)).isEmpty(),
            "Automatic crafter reused a stale match");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void ambiguousAutomaticChoicesAndNativePriorityAreOrderIndependent(GameTestHelper h) {
        var iron = lot("coal", IRON, 50);
        var dust = lot("coal", REDSTONE, 30);
        alternate(h, grid(2, sherd("blade"), iron), "heart_pottery_sherd", 4);
        alternate(h, grid(2, dust, sherd("blade")), "heartbreak_pottery_sherd", 2);
        var both = MaterialPurity.set(item("coal"), 50, Map.of(IRON, 20, REDSTONE, 30));
        reject(h, grid(2, sherd("blade"), both), "Different outputs shared a layout");
        reject(h, grid(2, both, sherd("blade")), "Mirroring resolved an ambiguous layout");
        var nativeGrid = grid(2, sherd("prize"), iron);
        nativeOnly(h, FIXTURE + "native_coal", nativeGrid);
        var level = h.getLevel();
        var result = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, nativeGrid, level)
            .orElseThrow().value().assemble(nativeGrid, level.registryAccess());
        h.assertTrue(ItemStack.matches(result, sherd("howl").copyWithCount(6)),
            "Native yield was penalized because the coal also supplied iron");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void ambiguousTagsContainersAndSpecialOutputsNeverGrantAnAlternative(GameTestHelper h) {
        var iron = item("iron_ingot");
        var substitute = lot("coal", IRON, 50);
        var guarded = Map.of("mixed_family", "snort", "mixed_form", "scrape", "mixed_unknown", "sheaf",
            "container_output", "brewer", "sequence_output", "danger", "component_output", "explorer");
        guarded.forEach((recipe, motif) -> {
            nativeOnly(h, FIXTURE + recipe, grid(2, sherd(motif), iron));
            reject(h, grid(2, sherd(motif), substitute), "Unsafe fixture " + recipe);
        });
        nativeOnly(h, FIXTURE + "container_input", grid(3, sherd("burn"), item("water_bucket"), iron));
        reject(h, grid(3, sherd("burn"), item("water_bucket"), substitute), "Refundable container");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void recyclingChainsReversibleProductsAndMineralPackingAreClosed(GameTestHelper h) {
        var half = lot("coal", IRON, 50);
        nativeOnly(h, FIXTURE + "salvage_start", grid(2, sherd("archer"), item("iron_ingot")));
        nativeOnly(h, FIXTURE + "salvage_middle", grid(1, sherd("angler")));
        nativeOnly(h, FIXTURE + "salvage_end", grid(1, sherd("arms_up")));
        reject(h, grid(2, sherd("archer"), half), "Two-step metal recovery");
        nativeOnly(h, FIXTURE + "reversible_entry", grid(2, sherd("miner"), item("iron_ingot")));
        nativeOnly(h, FIXTURE + "reversible_pack", grid(2, sherd("skull"), sherd("skull")));
        nativeOnly(h, FIXTURE + "reversible_unpack", grid(1, item("music_disc_11")));
        reject(h, grid(2, sherd("miner"), half), "Reversible output");
        var zinc = item("create:zinc_ingot");
        var substitute = lot("copper_ingot", ZINC, 30);
        reject(h, grid(3, zinc, zinc, zinc, zinc, substitute, zinc, zinc, zinc, zinc), "Zinc compression");
        nativeOnly(h, "create:crafting/materials/copper_nugget", grid(1, substitute));
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void automaticDiscoveryCannotBypassPrecisionPartsOrDedicatedMachineRecipes(GameTestHelper h) {
        var plate = lot("create:copper_sheet", IRON, 30);
        var iron = item("create:iron_sheet");
        var alloy = item("create:andesite_alloy");
        var casing = item("create:andesite_casing");
        reject(h, grid(3, EMPTY, alloy, EMPTY, plate, alloy, iron, iron, iron, iron),
            "A precision whisk used an automatic recipe");
        reject(h, grid(3, plate, iron, iron, alloy, alloy, alloy, EMPTY, casing, EMPTY),
            "Only one plate replaced in a dedicated plough recipe");
        reject(h, grid(3, EMPTY, plate, EMPTY, plate, lot("coal", IRON, 30), plate, EMPTY, casing, EMPTY),
            "Both dedicated saw roles replaced at once");
        var complete = grid(3, plate, lot("create:copper_sheet", IRON, 20), plate, alloy, alloy, alloy, EMPTY, casing, EMPTY);
        nativeOnly(h, "create_faults:byproduct/mechanical_plough", complete);
        var level = h.getLevel();
        var machine = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, complete, level)
            .orElseThrow().value().assemble(complete, level.registryAccess());
        var state = MachineItems.snapshot(machine);
        h.assertTrue(StockEffects.read(state).fraction() == 20 && state.getInt("scrap_count") == 0,
            "Dedicated machine lost its penalty or could return scrap");
        h.succeed();
    }

    private static RecipeHolder<?> policy(GameTestHelper h, boolean automatic, String... exclude) {
        var json = new JsonObject();
        var excluded = new JsonArray();
        for (var id : exclude) excluded.add(id);
        var id = ResourceLocation.parse("create_faults:mixture_crafting");
        json.addProperty("type", id.toString());
        json.addProperty("automatic", automatic);
        json.add("exclude_recipes", excluded);
        var ops = h.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        return new RecipeHolder<>(id, Recipe.CODEC.parse(ops, json).getOrThrow());
    }

    private static RecipeHolder<?> synced(GameTestHelper h, RecipeHolder<?> recipe) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            RecipeHolder.STREAM_CODEC.encode(buffer, recipe);
            return RecipeHolder.STREAM_CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
    }

    private static RecipeHolder<?> loaded(GameTestHelper h, String id) {
        return h.getLevel().getRecipeManager().byKey(ResourceLocation.parse(id)).orElseThrow();
    }

    private static void isolatedResult(GameTestHelper h, RecipeManager manager, CraftingInput input, ItemStack expected) {
        var level = h.getLevel();
        var selected = manager.getRecipeFor(RecipeType.CRAFTING, input, level);
        if (expected.isEmpty()) {
            h.assertTrue(selected.isEmpty() && manager.getRecipesFor(RecipeType.CRAFTING, input, level).isEmpty(),
                "Disabled or omitted route matched " + input.items());
            return;
        }
        var result = selected.orElseThrow(() -> new IllegalStateException("No isolated route for " + input.items()));
        h.assertTrue(result.value() instanceof MixtureCraft
            && ItemStack.matches(result.value().assemble(input, level.registryAccess()), expected),
            "Isolated manager returned the wrong mixture for " + input.items());
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void replacementInvalidatesOldResultsAndHonorsSyncedPolicy(GameTestHelper h) {
        var level = h.getLevel();
        var manager = new RecipeManager(level.registryAccess());
        var common = loaded(h, FIXTURE + "tag_equivalent");
        var other = loaded(h, FIXTURE + "choice_iron");
        var approved = loaded(h, "minecraft:torch");
        var active = policy(h, true);
        var sample = grid(2, item("echo_shard"), lot("coal", IRON, 50));
        var control = grid(2, sherd("blade"), lot("coal", IRON, 50));
        var torch = grid(1, lot("iron_ingot", Minerals.COAL, 50), item("stick"));
        var expected = sherd("heart").copyWithCount(3);

        manager.replaceRecipes(List.of(active, common, other, approved));
        isolatedResult(h, manager, sample, expected);
        var original = MixtureIndex.get(manager, level);
        var stale = manager.getRecipeFor(RecipeType.CRAFTING, sample, level).orElseThrow();
        manager.replaceRecipes(List.of(active, other, approved));
        h.assertTrue(!original.valid() && stale.value().assemble(sample, level.registryAccess()).isEmpty(),
            "Replacement left a cached result executable");
        isolatedResult(h, manager, sample, EMPTY);
        isolatedResult(h, manager, control, sherd("heart").copyWithCount(4));

        manager.replaceRecipes(List.of(synced(h, policy(h, false)), common, other, approved));
        isolatedResult(h, manager, sample, EMPTY);
        isolatedResult(h, manager, control, EMPTY);
        isolatedResult(h, manager, torch, item("torch").copyWithCount(2));
        var nativeGrid = grid(2, item("echo_shard"), item("iron_ingot"));
        h.assertTrue(manager.getRecipeFor(RecipeType.CRAFTING, nativeGrid, level).orElseThrow().id().equals(common.id()),
            "Disabling automatic discovery disabled the original recipe");

        manager.replaceRecipes(List.of(synced(h, policy(h, true, common.id().toString())), common, other, approved));
        isolatedResult(h, manager, sample, EMPTY);
        isolatedResult(h, manager, control, sherd("heart").copyWithCount(4));
        alternate(h, sample, "heart_pottery_sherd", 3);
        manager.replaceRecipes(List.of(synced(h, active), synced(h, common), other, approved));
        isolatedResult(h, manager, sample, expected);
        h.assertTrue(MixtureIndex.get(manager, level) != original && !original.valid(),
            "Reload revived the discarded index");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void equivalentUnknownIngotsDoNotBroadenPrivateItemRecipes(GameTestHelper h) {
        // Only the shared c:ingots/iron tag names this test-only stand-in. It has no mineral registration.
        var equivalent = sherd("plenty");
        h.assertTrue(Minerals.form(equivalent) == null, "The fixture unexpectedly became a registered material");
        nativeOnly(h, FIXTURE + "tag_equivalent", grid(2, item("echo_shard"), equivalent));
        nativeOnly(h, FIXTURE + "tag_equivalent", grid(2, item("echo_shard"), item("iron_ingot")));
        nativeOnly(h, FIXTURE + "tag_private", grid(2, item("armadillo_scute"), equivalent));
        var shared = grid(2, item("echo_shard"), lot("coal", IRON, 50));
        var exact = grid(2, item("armadillo_scute"), lot("coal", IRON, 50));
        alternate(h, shared, "heart_pottery_sherd", 3);
        reject(h, exact, "Private item matched through its shared tag");
        reject(h, grid(2, item("armadillo_scute"), item("iron_ingot")), "Private item matched a normal ingot");

        var manager = new RecipeManager(h.getLevel().registryAccess());
        manager.replaceRecipes(List.of(synced(h, policy(h, true)),
            synced(h, loaded(h, FIXTURE + "tag_equivalent")), synced(h, loaded(h, FIXTURE + "tag_private"))));
        isolatedResult(h, manager, shared, sherd("heart").copyWithCount(3));
        isolatedResult(h, manager, exact, EMPTY);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void newReclaimRoutesDisableOnlyRiskyAlternatives(GameTestHelper h) {
        var level = h.getLevel();
        var manager = new RecipeManager(level.registryAccess());
        var marker = policy(h, true);
        var bucket = loaded(h, "minecraft:bucket");
        var press = loaded(h, "create:pressing/iron_ingot");
        var half = lot("coal", IRON, 50);
        var grid = grid(3, half, EMPTY, half, EMPTY, half, EMPTY);
        var type = com.simibubi.create.AllRecipeTypes.PRESSING.getType();
        manager.replaceRecipes(List.of(marker, bucket, press));
        isolatedResult(h, manager, grid, item("bucket"));
        h.assertTrue(MixtureIndex.get(manager, level).process(type, half) != null, "Missing original press route");
        manager.replaceRecipes(List.of(marker, bucket, press, reclaim("bucket"), reclaim("create:iron_sheet")));
        isolatedResult(h, manager, grid, EMPTY);
        h.assertTrue(MixtureIndex.get(manager, level).process(type, half) == null, "Recovered an ingot from a trace plate");
        var iron = item("iron_ingot");
        var ordinary = grid(3, iron, EMPTY, iron, EMPTY, iron, EMPTY);
        h.assertTrue(manager.getRecipeFor(RecipeType.CRAFTING, ordinary, level).orElseThrow().id().equals(bucket.id()),
            "Scrap protection disabled native crafting");
        h.succeed();
    }

    private static void compareNative(GameTestHelper h, RecipeManager manager, CraftingInput input) {
        var level = h.getLevel();
        var registry = level.registryAccess();
        var initial = input.items().stream().map(ItemStack::copy).toList();
        var full = manager.getAllRecipesFor(RecipeType.CRAFTING).stream()
            .filter(holder -> holder.value().matches(input, level)).toList();
        var sorted = full.stream().sorted(java.util.Comparator.comparing(
            holder -> holder.value().getResultItem(registry).getDescriptionId())).toList();
        var found = manager.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        h.assertTrue(!full.isEmpty() && full.getFirst().equals(found)
            && ItemStack.matches(full.getFirst().value().assemble(input, registry), found.value().assemble(input, registry))
            && sorted.equals(manager.getRecipesFor(RecipeType.CRAFTING, input, level)),
            "Native matches or order changed for " + initial);
        for (int i = 0; i < initial.size(); i++)
            h.assertTrue(ItemStack.matches(initial.get(i), input.getItem(i)), "Native lookup changed input " + i);
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void layoutFilterPreservesNativeOrderHolesMirroringAndWorldDependentRecipes(GameTestHelper h) {
        var level = h.getLevel();
        var manager = new RecipeManager(level.registryAccess());
        boolean[] active = {false};
        var dynamic = new net.minecraft.world.item.crafting.ShapelessRecipe("",
            net.minecraft.world.item.crafting.CraftingBookCategory.MISC, item("stick"),
            net.minecraft.core.NonNullList.of(net.minecraft.world.item.crafting.Ingredient.EMPTY,
                net.minecraft.world.item.crafting.Ingredient.of(Items.STICK))) {
            @Override public boolean matches(CraftingInput input, net.minecraft.world.level.Level world) {
                return active[0] && world == level && input.ingredientCount() == 2;
            }
        };
        var custom = new RecipeHolder<>(ResourceLocation.parse(FIXTURE + "dynamic"), dynamic);
        var coal = loaded(h, FIXTURE + "native_coal");
        var iron = loaded(h, FIXTURE + "choice_iron");
        var marker = policy(h, true);
        manager.replaceRecipes(List.of(custom, coal, iron, marker));
        var sample = grid(2, sherd("blade"), lot("coal", IRON, 50));
        var normal = grid(2, lot("coal", IRON, 50), sherd("prize"));
        for (int i = 0; i < 16; i++) {
            active[0] = i % 2 == 0;
            compareNative(h, manager, normal);
            if (active[0]) compareNative(h, manager, sample);
            else isolatedResult(h, manager, sample, sherd("heart").copyWithCount(4));
            if (i == 7) manager.replaceRecipes(List.of(coal, iron, marker, custom));
        }
        var ingot = lot("iron_ingot", REDSTONE, 25);
        compareNative(h, level.getRecipeManager(), grid(3, ingot, EMPTY, ingot, EMPTY, ingot, EMPTY));
        compareNative(h, level.getRecipeManager(), grid(1, lot("copper_ingot", ZINC, 30)));
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void repeatedLayoutDoesNotReuseAssaysOrResolveAmbiguities(GameTestHelper h) {
        var manager = new RecipeManager(h.getLevel().registryAccess());
        manager.replaceRecipes(List.of(policy(h, true), loaded(h, FIXTURE + "choice_iron"),
            loaded(h, FIXTURE + "choice_redstone")));
        for (int i = 0; i < 100; i++) {
            int share = 1 + (i * 37) % 50;
            isolatedResult(h, manager, grid(2, sherd("blade"), lot("coal", IRON, share)),
                share < 10 ? EMPTY : sherd("heart").copyWithCount(Math.max(1, 8 * share / 100)));
            var mixed = MaterialPurity.set(item("coal"), 80 - share, Map.of(IRON, share, REDSTONE, 20));
            if (share >= 10) isolatedResult(h, manager, grid(2, sherd("blade"), mixed), EMPTY);
        }
        h.succeed();
    }

    private static RecipeHolder<?> reclaim(String material) {
        var recipe = new net.minecraft.world.item.crafting.SmeltingRecipe("",
            net.minecraft.world.item.crafting.CookingBookCategory.MISC,
            net.minecraft.world.item.crafting.Ingredient.of(item(material)), item("iron_ingot"), 0, 200);
        return new RecipeHolder<>(ResourceLocation.parse(FIXTURE + "reclaim_" + material.replace(':', '_')), recipe);
    }

    private static CraftingInput shovel(ResourceLocation target, int share) {
        var head = lot(IRON.equals(target) ? "coal" : "redstone", target, share);
        return grid(1, head, item("stick"), item("stick"));
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void oneUnitShovelsRequireEnoughMetalForTheRecoveredNugget(GameTestHelper h) {
        for (var mineral : List.of(IRON, GOLD)) {
            for (int share : List.of(10, 11))
                reject(h, shovel(mineral, share), "Recoverable nugget exceeds " + share + "% of " + mineral);
            var target = IRON.equals(mineral) ? "iron_shovel" : "golden_shovel";
            var tool = alternate(h, shovel(mineral, 12), target, 1);
            h.assertTrue(tool.getMaxDamage() == item(target).getMaxDamage() * 12 / 100 && tool.getDamageValue() == 0,
                "Incorrect lifetime for " + target);
        }
        h.succeed();
    }
}
