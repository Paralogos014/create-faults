package dev.createfaults.gametest;

import com.simibubi.create.AllItems;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import dev.createfaults.precision.HarvestPurity;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class PurityGameTests {
    private static ItemStack assay(Item item, int grade) {
        return MaterialPurity.set(new ItemStack(item), grade);
    }

    static ItemStack alloy(ItemStack stack, int precision, int purity) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt("CreateFaultsPrecision", precision));
        return MaterialPurity.set(stack, purity);
    }

    static ItemStack mixedAlloy(int precision, int purity) {
        return MaterialPurity.set(alloy(AllBlocks.ANDESITE_ALLOY_BLOCK.asStack(), precision, purity), purity,
            java.util.Map.of(Minerals.REDSTONE, 2, Minerals.COPPER, 3));
    }

    static void place(GameTestHelper h, BlockPos pos, ItemStack item) {
        h.setBlock(pos.below(), Blocks.STONE);
        h.setBlock(pos, Blocks.AIR);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.getAbilities().mayBuild = true;
        player.setItemInHand(InteractionHand.OFF_HAND, item);
        var support = h.absolutePos(pos.below());
        var hit = new BlockHitResult(Vec3.atCenterOf(support).add(0, .5, 0), Direction.UP, support, false);
        var result = item.useOn(new UseOnContext(player, InteractionHand.OFF_HAND, hit));
        h.assertTrue(result.consumesAction(), "Could not place assayed material");
    }

    static ItemStack drop(GameTestHelper h, BlockPos pos) {
        return dropAt(h, h.absolutePos(pos));
    }

    static ItemStack dropAt(GameTestHelper h, BlockPos absolute) {
        var state = h.getLevel().getBlockState(absolute);
        var drops = Block.getDrops(state, h.getLevel(), absolute, null, null, new ItemStack(Items.DIAMOND_PICKAXE));
        h.assertTrue(!drops.isEmpty(), "No drops for " + state + " at " + absolute);
        return drops.getFirst();
    }

    static void installLog(GameTestHelper h, BlockPos absolute, int grade) {
        var state = Blocks.OAK_LOG.defaultBlockState();
        h.getLevel().setBlockAndUpdate(absolute, state);
        HarvestPurity.placed(h.getLevel(), absolute, state, assay(Items.OAK_LOG, grade));
    }

    static void checkLog(GameTestHelper h, BlockPos absolute, int expected) {
        var actual = dropAt(h, absolute);
        h.assertTrue(actual.is(Items.OAK_LOG) && MaterialPurity.get(actual) == expected,
            "Unloading and reloading lost log purity at " + absolute);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void oresAndLogsHaveStableNaturalGrades(GameTestHelper h) {
        var pos = new BlockPos(2, 2, 2);
        for (var block : List.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_COPPER_ORE, Blocks.ANDESITE, Blocks.OAK_LOG)) {
            h.setBlock(pos, block);
            var first = drop(h, pos);
            int purity = MaterialPurity.get(first);
            h.assertTrue(MaterialPurity.has(first) && purity >= 40 && purity <= 80 && purity % 10 == 0,
                "Missing natural grade for " + first);
            h.assertTrue(MaterialPurity.get(drop(h, pos)) == purity, "Repeated loot query rerolled grade");
            var restored = ItemStack.parse(h.getLevel().registryAccess(), first.save(h.getLevel().registryAccess())).orElseThrow();
            h.assertTrue(MaterialPurity.has(restored) && MaterialPurity.get(restored) == purity, "Item save lost grade");
        }
        h.setBlock(pos, Blocks.STONE);
        h.assertTrue(!MaterialPurity.has(drop(h, pos)), "Ordinary cobblestone acquired a grade");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void offhandPlacementPreservesAssayAndCleansRemovedMarks(GameTestHelper h) {
        var pos = new BlockPos(2, 2, 2);
        place(h, pos, assay(Items.OAK_LOG, 93));
        h.assertTrue(MaterialPurity.get(drop(h, pos)) == 93, "Placing a log rerolled its purity");
        var absolute = h.absolutePos(pos);
        var serialized = h.getLevel().getChunkAt(absolute).writeAttachmentsToNBT(h.getLevel().registryAccess());
        h.assertTrue(serialized != null && serialized.contains("create_faults:placed_materials"), "No persisted chunk assay");
        h.getLevel().destroyBlock(absolute, true);
        var items = h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(absolute).inflate(1),
            entity -> entity.getItem().is(Items.OAK_LOG));
        h.assertTrue(items.size() == 1 && MaterialPurity.get(items.getFirst().getItem()) == 93, "Real mining lost previous purity");
        h.runAfterDelay(2, () -> {
            h.setBlock(pos, Blocks.OAK_LOG);
            var fresh = drop(h, pos);
            h.assertTrue(MaterialPurity.has(fresh) && MaterialPurity.get(fresh) <= 80, "Removed log contaminated a new tree");
            place(h, pos, new ItemStack(Items.IRON_ORE));
            var raw = drop(h, pos);
            h.assertTrue(raw.is(Items.RAW_IRON) && MaterialPurity.get(raw) == MaterialPurity.DEFAULT, "Untagged ore gained a natural reroll");
            place(h, pos, assay(Items.IRON_ORE, 87));
            h.assertTrue(MaterialPurity.get(drop(h, pos)) == 87, "Silk Touch ore was rerolled on placement and mining");
            var state = h.getBlockState(pos);
            h.setBlock(pos, Blocks.AIR);
            var afterRemoval = Block.getDrops(state, h.getLevel(), absolute, null, null, new ItemStack(Items.DIAMOND_PICKAXE)).getFirst();
            h.assertTrue(MaterialPurity.get(afterRemoval) == 87, "Loot computed after removing the block lost purity");
            h.setBlock(pos, state);
            h.assertTrue(MaterialPurity.get(drop(h, pos)) <= 80, "Same-tick replacement inherited the previous ore's purity");
            place(h, pos, assay(Items.COPPER_BLOCK, 91));
            h.setBlock(pos, Blocks.EXPOSED_COPPER);
            h.setBlock(pos, Blocks.WAXED_EXPOSED_COPPER);
            h.assertTrue(MaterialPurity.get(drop(h, pos)) == 91, "Oxidation or waxing erased copper purity");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 45)
    public static void pistonMovesAssayedLogWithoutReroll(GameTestHelper h) {
        var pos = new BlockPos(3, 2, 2);
        h.setBlock(pos.east(), Blocks.AIR);
        place(h, pos, assay(Items.OAK_LOG, 91));
        h.setBlock(pos.west(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
        h.setBlock(pos.west(2), Blocks.REDSTONE_BLOCK);
        h.runAfterDelay(10, () -> {
            h.assertBlockPresent(Blocks.OAK_LOG, pos.east());
            h.assertTrue(MaterialPurity.get(drop(h, pos.east())) == 91, "Piston rerolled a placed log");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 60, batch = "native_multiblock")
    public static void rotatingContraptionRetainsIndividualAssaysAcrossSave(GameTestHelper h) {
        var center = new BlockPos(3, 2, 3);
        place(h, center, assay(Items.OAK_LOG, 93));
        place(h, center.east(), assay(Items.OAK_LOG, 29));
        place(h, center.west(), mixedAlloy(77, 95));
        h.setBlock(center.above(), Blocks.SLIME_BLOCK);
        h.setBlock(center.east().above(), Blocks.SLIME_BLOCK);
        h.setBlock(center.west().above(), Blocks.SLIME_BLOCK);
        h.setBlock(center.below(), AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        h.runAfterDelay(5, () -> {
            MechanicalBearingBlockEntity bearing = h.getBlockEntity(center.below());
            bearing.assemble();
            var entity = bearing.getMovedContraption();
            h.assertTrue(entity != null, "Assayed log bearing did not assemble");
            var saved = entity.getContraption().writeNBT(h.getLevel().registryAccess(), false);
            var restored = Contraption.fromNBT(h.getLevel(), saved, false);
            var copy = restored.writeNBT(h.getLevel().registryAccess(), false);
            h.assertTrue(saved.getCompound("CreateFaultsMaterialGrades").size() == 3
                && saved.getCompound("CreateFaultsMaterialGrades").equals(copy.getCompound("CreateFaultsMaterialGrades")),
                "Contraption save and reload changed material grades");
            entity.setAngle(90);
            var transform = new StructureTransform(h.absolutePos(center), 0, 90, 0);
            bearing.disassemble();
            var rotated = transform.apply(BlockPos.ZERO.east());
            h.assertTrue(MaterialPurity.get(drop(h, center)) == 93 && MaterialPurity.get(dropAt(h, rotated)) == 29,
                "Bearing rotation swapped or renewed material grades");
            var alloy = dropAt(h, transform.apply(BlockPos.ZERO.west()));
            h.assertTrue(Precision.of(alloy) == 77 && MaterialPurity.get(alloy) == 95, "Bearing rotation changed alloy quality");
            h.assertTrue(MaterialPurity.impurities(alloy).equals(MaterialPurity.impurities(mixedAlloy(77, 95))),
                "Bearing rotation lost alloy companions");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void reversibleAlloyPackingRequiresOneBatchAndCannotImproveIt(GameTestHelper h) {
        var level = h.getLevel();
        var slots = new java.util.ArrayList<ItemStack>();
        slots.add(alloy(AllItems.ANDESITE_ALLOY.asStack(), 2, 43));
        for (int i = 1; i < 9; i++) slots.add(alloy(AllItems.ANDESITE_ALLOY.asStack(), 96, 88));
        var pos = new BlockPos(3, 2, 2);
        h.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(3, 3, slots), level).isEmpty(),
            "Mixed-precision alloy must not be compressed");
        slots.replaceAll(stack -> alloy(AllItems.ANDESITE_ALLOY.asStack(), 2, 83));
        for (int round = 0; round < 3; round++) {
            var grid = CraftingInput.of(3, 3, slots);
            var pack = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow().value();
            var block = pack.assemble(grid, level.registryAccess());
            h.assertTrue(block.is(AllBlocks.ANDESITE_ALLOY_BLOCK.asItem())
                && Precision.of(block) == 2 && MaterialPurity.get(block) == 83, "Packing changed alloy quality");
            place(h, pos, block);
            var mined = drop(h, pos);
            h.assertTrue(Precision.of(mined) == 2 && MaterialPurity.get(mined) == 83, "Placement renewed alloy quality");
            var single = CraftingInput.of(1, 1, List.of(mined));
            var unpack = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, single, level).orElseThrow().value();
            var ingots = unpack.assemble(single, level.registryAccess());
            h.assertTrue(ingots.is(AllItems.ANDESITE_ALLOY.asItem()) && ingots.getCount() == 9
                && Precision.of(ingots) == 2 && MaterialPurity.get(ingots) == 83, "Unpacking improved or reset alloy quality");
            slots.replaceAll(stack -> ingots.copyWithCount(1));
        }
        // The transparent precision-only mark must not manufacture a purity tag on legacy stock.
        var legacy = AllBlocks.ANDESITE_ALLOY_BLOCK.asStack();
        CustomData.update(DataComponents.CUSTOM_DATA, legacy, tag -> tag.putInt("CreateFaultsPrecision", 98));
        place(h, pos, legacy);
        var mined = drop(h, pos);
        h.assertTrue(Precision.of(mined) == 98 && !MaterialPurity.has(mined), "Precision-only placement changed legacy stock");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void actualCompressionConsumesOnePerSlotAndPreservesPurity(GameTestHelper h) {
        var level = h.getLevel();
        var slots = new java.util.ArrayList<ItemStack>();
        slots.add(assay(Items.IRON_INGOT, 100).copyWithCount(64));
        for (int i = 0; i < 8; i++) slots.add(assay(Items.IRON_INGOT, 46));
        h.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(3, 3, slots), level).isEmpty(),
            "Cross-batch compression would change the assays");
        slots.replaceAll(stack -> assay(Items.IRON_INGOT, 52).copyWithCount(stack.getCount()));
        var grid = CraftingInput.of(3, 3, slots);
        var pack = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow().value();
        var block = pack.assemble(grid, level.registryAccess());
        h.assertTrue(block.is(Items.IRON_BLOCK) && MaterialPurity.get(block) == 52
            && slots.getFirst().getCount() == 64 && !MaterialPurity.has(pack.getResultItem(level.registryAccess())),
            "Compression used inventory stack sizes or mutated the shared recipe");
        var single = CraftingInput.of(1, 1, List.of(block));
        var unpack = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, single, level).orElseThrow().value();
        var ingots = unpack.assemble(single, level.registryAccess());
        h.assertTrue(ingots.is(Items.IRON_INGOT) && ingots.getCount() == 9 && MaterialPurity.get(ingots) == 52,
            "Compression followed by unpacking changed purity or material count");
        var lines = ingots.getTooltipLines(Item.TooltipContext.of(level), h.makeMockPlayer(GameType.SURVIVAL), TooltipFlag.Default.NORMAL);
        h.assertTrue(lines.stream().anyMatch(line -> line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
            && text.getKey().equals("create_faults.purity.value") && java.util.Arrays.equals(text.getArgs(), new Object[]{52})),
            "Tooltip did not show the actual grade");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void targetCurvesAndMaterialConversionsRespectComposition(GameTestHelper h) {
        h.assertTrue(MaterialPurity.score(assay(Items.RAW_COPPER, 90)) > MaterialPurity.score(assay(Items.RAW_COPPER, 70)), "Copper did not benefit from refining");
        for (Item item : List.of(Items.OAK_LOG, Items.OAK_PLANKS, AllItems.BRASS_INGOT.asItem())) {
            h.assertTrue(MaterialPurity.score(assay(item, 70)) == 1
                && MaterialPurity.score(assay(item, 80)) < 1 && MaterialPurity.score(assay(item, 60)) < 1,
                "Target-composition material ignores excessive or insufficient concentration");
        }
        var template = new ItemStack(Items.IRON_BLOCK);
        CustomData.update(DataComponents.CUSTOM_DATA, template, tag -> tag.putString("other_mod", "kept"));
        var result = MaterialPurity.transfer(template, List.of(assay(Items.IRON_INGOT, 43).copyWithCount(8),
            assay(Items.IRON_INGOT, 80), assay(Items.OAK_LOG, 100).copyWithCount(64)));
        h.assertTrue(MaterialPurity.get(result) == 47 && !MaterialPurity.has(template), "Unrelated feed, rounding, or shared template changed grade");
        h.assertTrue(result.get(DataComponents.CUSTOM_DATA).copyTag().getString("other_mod").equals("kept"), "Foreign metadata lost");
        h.assertTrue(MaterialPurity.get(MaterialPurity.transfer(new ItemStack(Items.IRON_INGOT, 9), List.of(result))) == 47, "Unpacking renewed material");
        var smelt = new SmeltingRecipe("", CookingBookCategory.MISC, Ingredient.of(Items.RAW_IRON), new ItemStack(Items.IRON_INGOT), 0, 1);
        var ingot = smelt.assemble(new SingleRecipeInput(assay(Items.RAW_IRON, 81)), h.getLevel().registryAccess());
        h.assertTrue(MaterialPurity.get(ingot) == 81, "Smelting erased feed purity");
        h.assertTrue(MaterialPurity.get(MaterialPurity.transfer(AllItems.IRON_SHEET.asStack(), List.of(ingot))) == 81, "Rolling erased metal purity");
        h.assertTrue(!MaterialPurity.has(MaterialPurity.set(new ItemStack(Items.PAPER), 99)), "Unrelated item was modified");
        h.succeed();
    }
}
