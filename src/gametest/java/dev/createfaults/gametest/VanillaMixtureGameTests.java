package dev.createfaults.gametest;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureCraft;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import dev.createfaults.CreateFaults;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.createmod.catnip.math.Pointing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrafterBlock;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.createfaults.api.Minerals.COAL;
import static dev.createfaults.api.Minerals.IRON;
import static dev.createfaults.api.Minerals.REDSTONE;
import static net.minecraft.world.item.ItemStack.EMPTY;

@EventBusSubscriber(modid = CreateFaults.ID)
@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class VanillaMixtureGameTests {
    @SubscribeEvent
    public static void registerExtension(TagsUpdatedEvent event) {
        for (var name : List.of("mixture_adapter", "mixture_wrong_result"))
            Mixtures.allowCraft(ResourceLocation.fromNamespaceAndPath("create_faults_crafting", name),
                ResourceLocation.withDefaultNamespace("book"));
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void thirdPartyOptInPinsTheOutput(GameTestHelper h) {
        var slots = List.of(new ItemStack(Items.FEATHER), lot(Items.COAL, IRON, 50), new ItemStack(Items.LEATHER));
        craft(h, CraftingInput.of(3, 1, slots), Items.BOOK, 1);
        reject(h, CraftingInput.of(1, 3, slots), "Mismatched output accepted a mixture");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 45)
    public static void allVanillaRoutesUseTheLoadedPatterns(GameTestHelper h) {
        var level = h.getLevel();
        var manager = level.getRecipeManager();
        int tested = 0, blocked = 0;
        for (String name : MixtureCraft.VANILLA.stream().sorted().toList()) {
            var recipe = manager.byKey(ResourceLocation.withDefaultNamespace(name)).orElseThrow().value();
            var slots = new java.util.ArrayList<ItemStack>();
            for (var cell : recipe.getIngredients()) {
                var samples = cell.getItems();
                if (samples.length == 0) { slots.add(EMPTY); continue; }
                var material = java.util.Arrays.stream(samples).filter(Minerals::isUnit).findFirst();
                slots.add(material.isPresent() ? lot(name.equals("blue_dye") ? Items.COAL : AllItems.ZINC_INGOT.asItem(),
                    Minerals.family(material.get().getItem()), 50) : samples[0].copy());
            }
            int w = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : slots.size();
            var grid = CraftingInput.of(w, slots.size() / w, slots);
            var found = manager.getRecipeFor(RecipeType.CRAFTING, grid, level);
            if (name.equals("diorite") || name.equals("granite")) {
                // Create: crushing diorite can return quartz, milling granite -> washing red sand can return gold.
                h.assertTrue(found.isEmpty(), "Recoverable " + name + " accepted a quartz substitution");
                var real = slots.stream().map(s -> MaterialPurity.has(s) ? new ItemStack(Items.QUARTZ) : s).toList();
                h.assertTrue(manager.getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(w, slots.size() / w, real), level)
                    .orElseThrow().id().equals(ResourceLocation.withDefaultNamespace(name)), "Missing original " + name);
                blocked++;
                continue;
            }
            h.assertTrue(found.isPresent() && found.get().value() instanceof MixtureCraft,
                "Missing mixture for " + name + " using " + slots + " found " + found);
            var result = found.orElseThrow().value().assemble(grid, level.registryAccess());
            var ref = recipe.getResultItem(level.registryAccess());
            h.assertTrue(result.is(ref.getItem()) && result.getCount() == Math.max(1, ref.getCount()/2), "Bad yield for " + name);
            if (ref.isDamageableItem()) assertTool(h, result, ref.getItem(), 50);
            tested++;
        }
        h.assertTrue(tested == 86 && blocked == 2, "Unexpected vanilla mixture decisions");
        CreateFaults.LOGGER.info("FAULTS_MIXTURE_ROUTES_PASSED count={} enabled={} recoveryBlocked={}",
            tested + blocked, tested, blocked);
        h.succeed();
    }

    private static ItemStack lot(Item base, ResourceLocation secondary, int percent) {
        return MaterialPurity.set(new ItemStack(base), 100 - percent, Map.of(secondary, percent));
    }

    private static CraftingInput torch(ItemStack feed) {
        return CraftingInput.of(1, 2, List.of(feed, new ItemStack(Items.STICK)));
    }

    private static CraftingInput pick(ItemStack left, ItemStack center, ItemStack right) {
        return CraftingInput.of(3, 3, List.of(left, center, right, EMPTY, new ItemStack(Items.STICK), EMPTY,
            EMPTY, new ItemStack(Items.STICK), EMPTY));
    }

    private static ItemStack craft(GameTestHelper h, CraftingInput grid, Item item, int count) {
        var level = h.getLevel();
        var original = grid.items().stream().map(ItemStack::copy).toList();
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level)
            .orElseThrow(() -> new IllegalStateException("No recipe for " + item + " using " + original));
        var output = recipe.value().assemble(grid, level.registryAccess());
        h.assertTrue(output.is(item) && output.getCount() == count,
            "Expected " + count + " " + item + " from " + original + ", got " + output);
        h.assertTrue(ItemStack.matches(output, recipe.value().assemble(grid, level.registryAccess())),
            "Repeated preview changed " + item);
        var returns = level.getRecipeManager().getRemainingItemsFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(returns.stream().allMatch(ItemStack::isEmpty), "A whole unit or its primary was refunded: " + returns);
        for (int i = 0; i < grid.size(); i++) {
            h.assertTrue(ItemStack.matches(original.get(i), grid.getItem(i)), "Preview changed ingredient " + i);
        }
        return output;
    }

    private static void reject(GameTestHelper h, CraftingInput grid, String reason) {
        var level = h.getLevel();
        h.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).isEmpty(), reason);
    }

    private static void assertTool(GameTestHelper h, ItemStack output, Item type, int share) {
        int maximum = new ItemStack(type).getMaxDamage() * share / 100;
        h.assertTrue(output.is(type) && output.getCount() == 1
            && output.getOrDefault(DataComponents.MAX_DAMAGE, 0) == maximum && output.getDamageValue() == 0,
            "Expected a new " + type + " capped at " + maximum + ", got " + output + " with " + output.getMaxDamage());
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void coalSuppliesIronAndWeakestSubstituteSetsToolLifetime(GameTestHelper h) {
        var half = lot(Items.COAL, IRON, 50);
        var iron = new ItemStack(Items.IRON_INGOT);
        var bucket = CraftingInput.of(3, 2, List.of(half, EMPTY, half.copy(), EMPTY, half.copy(), EMPTY));
        craft(h, bucket, Items.BUCKET, 1);
        assertTool(h, craft(h, pick(half, iron, half.copy()), Items.IRON_PICKAXE, 1), Items.IRON_PICKAXE, 50);
        var lower = lot(Items.REDSTONE, IRON, 27);
        var tool = craft(h, pick(half, lower, iron), Items.IRON_PICKAXE, 1);
        assertTool(h, tool, Items.IRON_PICKAXE, 27);
        var registries = h.getLevel().registryAccess();
        assertTool(h, ItemStack.parse(registries, tool.save(registries)).orElseThrow(), Items.IRON_PICKAXE, 27);
        var shears = CraftingInput.of(2, 2, List.of(lot(Items.LAPIS_LAZULI, IRON, 30), EMPTY, EMPTY, iron));
        assertTool(h, craft(h, shears, Items.SHEARS, 1), Items.SHEARS, 30);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void nativeRecipesWinAndEqualTorchChoicesAreRejected(GameTestHelper h) {
        var gem = lot(Items.DIAMOND, IRON, 30);
        assertTool(h, craft(h, pick(gem, gem.copy(), gem.copy()), Items.DIAMOND_PICKAXE, 1), Items.DIAMOND_PICKAXE, 100);
        craft(h, torch(lot(Items.COAL, REDSTONE, 30)), Items.TORCH, 4);
        craft(h, torch(lot(Items.IRON_INGOT, REDSTONE, 30)), Items.REDSTONE_TORCH, 1);
        craft(h, torch(lot(Items.IRON_INGOT, COAL, 50)), Items.TORCH, 2);
        craft(h, torch(lot(Items.IRON_INGOT, COAL, 49)), Items.TORCH, 1);
        var ambiguous = MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 60, Map.of(REDSTONE, 20, COAL, 20));
        reject(h, torch(ambiguous), "Ambiguous feed chose a torch based on recipe iteration order");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void minimumShareAndSmeltingBoundariesApplyToActualStacks(GameTestHelper h) {
        reject(h, torch(lot(Items.IRON_INGOT, REDSTONE, 9)), "Nine percent counted as usable redstone");
        craft(h, torch(lot(Items.IRON_INGOT, REDSTONE, 10)), Items.REDSTONE_TORCH, 1);
        for (var invalid : List.of(Items.IRON_ORE, Items.RAW_IRON, Items.IRON_NUGGET, Items.IRON_BLOCK,
                AllItems.CRUSHED_IRON.asItem(), AllItems.IRON_SHEET.asItem())) {
            reject(h, torch(lot(invalid, REDSTONE, 30)), "Wrong shape supplied redstone: " + invalid);
        }
        var coal = lot(Items.COAL, IRON, 50);
        var iron = new ItemStack(Items.IRON_INGOT);
        var mixed = CraftingInput.of(3, 3, List.of(iron, iron, iron, iron, coal, iron, iron, iron, iron));
        reject(h, mixed, "Eight ingots and one substitute produced a storage block");
        reject(h, CraftingInput.of(1, 1, List.of(coal)), "A substitute turned directly into nuggets");
        craft(h, CraftingInput.of(3, 3, java.util.stream.Stream.generate(coal::copy).limit(9).toList()),
            Items.COAL_BLOCK, 1);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void automaticCraftingRechecksCompositionAndScalesOnlyOnce(GameTestHelper h) {
        var level = h.getLevel();
        var fuel = lot(Items.IRON_INGOT, COAL, 50);
        var grid = torch(fuel);
        var expected = craft(h, grid, Items.TORCH, 2);
        var cached = CrafterBlock.getPotentialResults(level, grid).orElseThrow();
        h.assertTrue(ItemStack.matches(expected, cached.value().assemble(grid, level.registryAccess())),
            "Vanilla crafter changed the torch yield");
        h.assertTrue(CrafterBlock.getPotentialResults(level, torch(new ItemStack(Items.IRON_INGOT))).isEmpty(),
            "Vanilla crafter reused a mixture recipe for plain iron");
        var torchGrid = new RecipeGridHandler.GroupedItems(fuel.copy());
        new RecipeGridHandler.GroupedItems(new ItemStack(Items.STICK)).mergeOnto(torchGrid, Pointing.UP);
        var torches = RecipeGridHandler.tryToApplyRecipe(level, torchGrid);
        h.assertTrue(torches != null && ItemStack.matches(expected, torches), "Mechanical crafter changed torch yield");

        var head = new RecipeGridHandler.GroupedItems(new ItemStack(Items.IRON_INGOT));
        new RecipeGridHandler.GroupedItems(lot(Items.COAL, IRON, 50)).mergeOnto(head, Pointing.RIGHT);
        new RecipeGridHandler.GroupedItems(lot(Items.COAL, IRON, 27)).mergeOnto(head, Pointing.LEFT);
        var handle = new RecipeGridHandler.GroupedItems(new ItemStack(Items.STICK));
        new RecipeGridHandler.GroupedItems(new ItemStack(Items.STICK)).mergeOnto(handle, Pointing.UP);
        handle.mergeOnto(head, Pointing.UP);
        var pick = RecipeGridHandler.tryToApplyRecipe(level, head);
        h.assertTrue(pick != null, "Mechanical crafter rejected a mixed pickaxe");
        assertTool(h, pick, Items.IRON_PICKAXE, 27);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    public static void shiftCraftConsumesWholeLotsAndDoesNotRefundThePrimary(GameTestHelper h) {
        var level = h.getLevel();
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, Blocks.CRAFTING_TABLE);
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "MixedTools"));
        var menu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(level, h.absolutePos(pos)));
        var mixture = lot(Items.COAL, IRON, 50);
        menu.getSlot(1).set(mixture.copyWithCount(3));
        menu.getSlot(2).set(new ItemStack(Items.IRON_INGOT, 2));
        menu.getSlot(3).set(mixture.copyWithCount(2));
        menu.getSlot(5).set(new ItemStack(Items.STICK, 2));
        menu.getSlot(8).set(new ItemStack(Items.STICK, 2));
        assertTool(h, menu.getSlot(0).getItem(), Items.IRON_PICKAXE, 50);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        int crafted = 0;
        for (var stack : player.getInventory().items) {
            if (stack.isEmpty()) continue;
            assertTool(h, stack, Items.IRON_PICKAXE, 50);
            crafted++;
        }
        h.assertTrue(crafted == 2 && ItemStack.matches(menu.getSlot(1).getItem(), mixture),
            "Shift crafting lost stock or returned the primary material");
        for (int slot : List.of(0, 2, 3, 5, 8)) {
            h.assertTrue(menu.getSlot(slot).getItem().isEmpty(), "Unexpected item in slot " + slot);
        }
        h.succeed();
    }
}
