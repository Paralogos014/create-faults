package dev.createfaults.feeding;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import dev.createfaults.CreateFaults;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import dev.createfaults.precision.MixtureCraft;
import net.createmod.catnip.math.Pointing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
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

import static dev.createfaults.api.Minerals.*;
import static net.minecraft.world.item.ItemStack.EMPTY;

/** Regression checks for native material identity, competing substitutions and real workbench debits. */
@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class RecipePriorityGameTests {
    private static ItemStack lot(Item type, ResourceLocation trace, int amount) {
        return MaterialPurity.set(new ItemStack(type), 100 - amount, Map.of(trace, amount));
    }

    private static ItemStack iron(int diamond) { return lot(Items.IRON_INGOT, DIAMOND, diamond); }
    private static ItemStack gem(int iron) { return lot(Items.DIAMOND, IRON, iron); }
    private static ItemStack stick() { return new ItemStack(Items.STICK); }

    private static ItemStack steel(int roll) {
        return Metallurgy.smelt(CreateFaults.CHARGE.toStack(), new ItemStack(Items.IRON_INGOT), roll);
    }

    private static void checkOutput(GameTestHelper h, String source, ItemStack actual, Item expected, int percent) {
        if (expected == Items.AIR) {
            h.assertTrue(actual == null || actual.isEmpty(), source + " must refuse ambiguous or invalid stock");
            return;
        }
        h.assertTrue(actual != null && actual.is(expected) && actual.getCount() == 1,
            source + " expected " + expected + ", got " + actual);
        var template = new ItemStack(expected);
        if (template.isDamageableItem()) {
            int maximum = template.getMaxDamage() * percent / 100;
            h.assertTrue(actual.getMaxDamage() == maximum && actual.getDamageValue() == 0,
                source + " expected max " + maximum + ", got " + actual.getMaxDamage());
        }
    }

    private static void checkGrid(GameTestHelper h, CraftingInput grid, Item expected, int percent) {
        var level = h.getLevel();
        var manager = level.getRecipeManager();
        var before = grid.items().stream().map(ItemStack::copy).toList();
        var one = manager.getRecipeFor(RecipeType.CRAFTING, grid, level);
        var all = manager.getRecipesFor(RecipeType.CRAFTING, grid, level);
        var cached = CrafterBlock.getPotentialResults(level, grid);
        if (expected == Items.AIR) {
            h.assertTrue(one.isEmpty() && all.isEmpty() && cached.isEmpty(),
                "Unexpected recipe for " + before + " " + one);
        } else {
            var key = BuiltInRegistries.ITEM.getKey(expected);
            h.assertTrue(one.isPresent() && all.size() == 1 && cached.isPresent(), "Missing unique " + key);
            for (var holder : List.of(one.orElseThrow(), all.getFirst(), cached.orElseThrow())) {
                boolean right = percent == 100 ? holder.id().equals(key)
                    : holder.value() instanceof MixtureCraft recipe && recipe.fromRecipe(key);
                h.assertTrue(right, "Wrong recipe route for " + key + " via " + holder.id());
                checkOutput(h, "Crafting " + key, holder.value().assemble(grid, level.registryAccess()), expected, percent);
            }
            h.assertTrue(manager.getRemainingItemsFor(RecipeType.CRAFTING, grid, level)
                .stream().allMatch(ItemStack::isEmpty), "Refunded an ingredient in " + key);
        }
        for (int i = 0; i < grid.size(); i++)
            h.assertTrue(ItemStack.matches(before.get(i), grid.getItem(i)), "Recipe lookup spent or changed batch " + i);
    }

    private static void sword(GameTestHelper h, ItemStack top, ItemStack middle, Item expected, int percent) {
        checkGrid(h, CraftingInput.of(1, 3, List.of(top, middle, stick())), expected, percent);
        var head = new RecipeGridHandler.GroupedItems(top.copy());
        var edge = new RecipeGridHandler.GroupedItems(middle.copy());
        new RecipeGridHandler.GroupedItems(stick()).mergeOnto(edge, Pointing.UP);
        edge.mergeOnto(head, Pointing.UP);
        checkOutput(h, "Mechanical crafter", RecipeGridHandler.tryToApplyRecipe(h.getLevel(), head), expected, percent);
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void swordPrimaryIdentityAndTwoWayThresholds(GameTestHelper h) {
        // Include deliberately constructed samples outside the standard furnace's 7..9% range.
        sword(h, iron(10), iron(30), Items.IRON_SWORD, 100);
        sword(h, gem(10), gem(30), Items.DIAMOND_SWORD, 100);
        sword(h, iron(50), iron(50), Items.IRON_SWORD, 100);
        sword(h, gem(50), gem(50), Items.DIAMOND_SWORD, 100);
        for (int d : List.of(9, 10, 30, 50)) {
            for (int i : List.of(9, 10, 30, 50)) {
                // Both possible OR neither possible means the result slot must stay empty.
                Item expected = (d >= 10) == (i >= 10) ? Items.AIR : d >= 10 ? Items.DIAMOND_SWORD : Items.IRON_SWORD;
                int share = Math.max(d, i);
                sword(h, iron(d), gem(i), expected, share);
                sword(h, gem(i), iron(d), expected, share);
            }
        }
        for (int roll = -1; roll <= 1; roll++) {
            var ingot = steel(roll);
            h.assertTrue(MaterialPurity.share(ingot, DIAMOND) == 8 + roll && Metallurgy.isSteel(ingot),
                "Unexpected diamond charge smelting range");
            sword(h, ingot, ingot.copy(), Items.IRON_SWORD, 100);
            sword(h, ingot, gem(30), Items.IRON_SWORD, 30);
            sword(h, ingot, gem(9), Items.AIR, 0);
        }
        CreateFaults.LOGGER.info("FAULTS_SWORD_PRIORITY_PASSED grids=45 native=7 single=15 ambiguous=18 below=5");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void otherIdenticalShapesRespectNativeAndRejectAmbiguousMaterials(GameTestHelper h) {
        for (int d : List.of(9, 10)) {
            var a = iron(d);
            var b = gem(30);
            var c = gem(20);
            // Even two diamonds against one ingot cannot break a tie. Weakest substitute is 20%.
            var pick = CraftingInput.of(3, 3, List.of(b, a, c, EMPTY, stick(), EMPTY, EMPTY, stick(), EMPTY));
            checkGrid(h, pick, d == 9 ? Items.IRON_PICKAXE : Items.AIR, 20);
            var boots = CraftingInput.of(3, 2, List.of(a, EMPTY, b, a.copy(), EMPTY, c));
            checkGrid(h, boots, d == 9 ? Items.IRON_BOOTS : Items.AIR, 20);
        }
        var gold = lot(Items.GOLD_INGOT, IRON, 30);
        var iron = lot(Items.IRON_INGOT, GOLD, 10);
        checkGrid(h, CraftingInput.of(2, 1, List.of(iron, gold)), Items.AIR, 0);
        checkGrid(h, CraftingInput.of(2, 1, List.of(gold, gold.copy())), Items.LIGHT_WEIGHTED_PRESSURE_PLATE, 100);
        checkGrid(h, CraftingInput.of(2, 1, List.of(iron, iron.copy())), Items.HEAVY_WEIGHTED_PRESSURE_PLATE, 100);
        checkGrid(h, CraftingInput.of(2, 1, List.of(lot(Items.IRON_INGOT, GOLD, 9), gold)),
            Items.HEAVY_WEIGHTED_PRESSURE_PLATE, 30);
        CreateFaults.LOGGER.info("FAULTS_SHAPE_PRIORITY_PASSED picks=2 boots=2 plates=4");
        h.succeed();
    }

    private static ServerPlayer bench(GameTestHelper h) {
        var level = h.getLevel();
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "SwordPriority"));
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, Blocks.CRAFTING_TABLE);
        var at = h.absolutePos(pos);
        player.setPos(at.getX() + .5, at.getY() + 1, at.getZ() + .5);
        player.containerMenu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(level, at));
        return player;
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void swordConflictClearsPreviewAndLeavesBothLotsUntouched(GameTestHelper h) {
        var player = bench(h);
        var menu = (CraftingMenu) player.containerMenu;
        var a = iron(10);
        var b = gem(30);
        menu.getSlot(2).set(a.copy());
        menu.getSlot(5).set(a.copy());
        menu.getSlot(8).set(stick());
        checkOutput(h, "Native preview", menu.getSlot(0).getItem(), Items.IRON_SWORD, 100);
        menu.getSlot(5).set(b.copy());
        checkOutput(h, "Conflicting preview", menu.getSlot(0).getItem(), Items.AIR, 0);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        h.assertTrue(ItemStack.matches(menu.getSlot(2).getItem(), a) && ItemStack.matches(menu.getSlot(5).getItem(), b)
            && ItemStack.matches(menu.getSlot(8).getItem(), stick()) && player.getInventory().isEmpty()
            && menu.getCarried().isEmpty(), "Ambiguous shift-click spent or granted items");
        menu.getSlot(2).set(steel(1));
        checkOutput(h, "Resolved preview", menu.getSlot(0).getItem(), Items.IRON_SWORD, 30);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        var items = player.getInventory().items.stream().filter(s -> !s.isEmpty()).toList();
        h.assertTrue(Feeding.empty(menu) && items.size() == 1, "Unexpected leftovers, duplicate or missing sword");
        checkOutput(h, "Taken sword", items.getFirst(), Items.IRON_SWORD, 30);
        CreateFaults.LOGGER.info("FAULTS_SWORD_DEBIT_PASSED conflictSpent=0 resolvedSpent=3 output=1 maxDamage={}",
            items.getFirst().getMaxDamage());
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void automaticSwordPlacementCannotForceAnAmbiguousOrDifferentRecipe(GameTestHelper h) {
        var player = bench(h);
        var menu = (CraftingMenu) player.containerMenu;
        var inventory = player.getInventory();
        var bag = Bags.PRODUCT.toStack();
        var ironSword = ResourceLocation.withDefaultNamespace("iron_sword");
        var gemSword = ResourceLocation.withDefaultNamespace("diamond_sword");
        var both = new FeedPlan.Options(true, true);
        h.assertTrue(Bags.insert(bag, iron(10).copyWithCount(2), false).isEmpty(), "Could not prepare two ingots");
        inventory.setItem(0, bag);
        inventory.setItem(1, stick());
        var before = bag.copy();
        var nativePlan = FeedPlan.resolve(player, ironSword, both);
        h.assertTrue(nativePlan != null && FeedPlan.resolve(player, gemSword, both) == null
            && ItemStack.matches(before, inventory.getItem(0)), "Requested recipe overrode the native sword");
        checkOutput(h, "Direct plan", nativePlan.result, Items.IRON_SWORD, 100);
        h.assertTrue(Bags.extract(bag, 0, 1, false).is(Items.IRON_INGOT) && Bags.insert(bag, gem(30), false).isEmpty(),
            "Could not prepare two conflicting lots");
        before = bag.copy();
        h.assertTrue(FeedPlan.resolve(player, ironSword, both) == null && FeedPlan.resolve(player, gemSword, both) == null
            && ItemStack.matches(before, inventory.getItem(0)) && Feeding.empty(menu), "Forced ambiguous recipe");
        h.assertTrue(Bags.extract(bag, 0, 1, false).is(Items.IRON_INGOT) && Bags.insert(bag, steel(1), false).isEmpty(),
            "Could not replace the test batch");
        before = bag.copy();
        h.assertTrue(FeedPlan.resolve(player, gemSword, both) == null
            && FeedPlan.resolve(player, ironSword, new FeedPlan.Options(true, false)) == null
            && FeedPlan.resolve(player, ironSword, new FeedPlan.Options(false, true)) == null
            && ItemStack.matches(before, inventory.getItem(0)), "Bypassed steel or substitution preference");
        var preview = Feeding.preview(player, new Feeding.Request(1, 1, ironSword.toString(), true, true));
        h.assertTrue(preview != null && preview.token() != 0 && Feeding.empty(menu)
            && ItemStack.matches(before, inventory.getItem(0)), "Preview spent or altered a batch");
        checkOutput(h, "Bag preview", preview.output(), Items.IRON_SWORD, 30);
        var ticket = new Feeding.Confirm(1, preview.token());
        h.assertTrue(Feeding.confirm(player, ticket) && Bags.total(inventory.getItem(0)) == 0 && inventory.getItem(1).isEmpty(),
            "Confirmation must spend exactly two bagged ingredients and one stick");
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        h.assertTrue(!Feeding.confirm(player, ticket) && Feeding.empty(menu)
            && inventory.countItem(Items.IRON_SWORD) == 1 && inventory.countItem(Items.DIAMOND_SWORD) == 0
            && inventory.countItem(Items.STICK) == 0 && inventory.countItem(Items.IRON_INGOT) == 0
            && inventory.countItem(Items.DIAMOND) == 0, "Replay or ingredient refund in bagged sword");
        CreateFaults.LOGGER.info("FAULTS_SWORD_BAG_PASSED conflictRejected=2 spent=3 outputs=1 replaysRejected=1 native=true");
        h.succeed();
    }
}
