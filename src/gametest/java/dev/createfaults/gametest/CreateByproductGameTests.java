package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.ByproductIngredient;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.StockEffects;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.COPPER;
import static dev.createfaults.api.Minerals.GOLD;
import static dev.createfaults.api.Minerals.IRON;
import static net.minecraft.world.item.ItemStack.EMPTY;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class CreateByproductGameTests {
    private static final String SUBSTITUTE = "create_faults:byproduct/";
    private static final String ORIGINAL = "create:crafting/kinetics/";

    private static ItemStack plate(ResourceLocation target, int percent) {
        var source = COPPER.equals(target) ? AllItems.IRON_SHEET.asStack() : AllItems.COPPER_SHEET.asStack();
        return MaterialPurity.set(source, 100 - percent, Map.of(target, percent));
    }

    private static CraftingInput grid(int width, ItemStack... slots) {
        return CraftingInput.of(width, slots.length / width, List.of(slots));
    }

    private static ItemStack craft(GameTestHelper h, String id, CraftingInput input) {
        var level = h.getLevel();
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        h.assertTrue(recipe.id().equals(ResourceLocation.parse(id)), "Expected " + id + ", got " + recipe.id());
        var result = recipe.value().assemble(input, level.registryAccess());
        h.assertTrue(FaultBehaviour.validSnapshot(MachineItems.snapshot(result)),
            "Missing or invalid wear for " + id + ": " + MachineItems.snapshot(result));
        h.assertTrue(result.getCount() == 1 && recipe.value().getRemainingItems(input).stream().allMatch(ItemStack::isEmpty),
            "Invalid stock consumption for " + id);
        return result;
    }

    private static ItemStack check(GameTestHelper h, String name, ResourceLocation mineral, int share, CraftingInput input) {
        var output = craft(h, SUBSTITUTE + name, input);
        var state = MachineItems.snapshot(output);
        var effects = StockEffects.read(state);
        var baseName = name.replace("_plates", "");
        String original = baseName.startsWith("calibrated_") ? "create_faults:" + baseName : ORIGINAL + baseName;
        var level = h.getLevel();
        var base = level.getRecipeManager().byKey(ResourceLocation.parse(original)).orElseThrow().value();
        h.assertTrue(output.is(base.getResultItem(level.registryAccess()).getItem()) && mineral.equals(effects.role())
            && effects.fraction() == share && state.getInt("precision") <= share && state.getInt("scrap_count") == 0,
            "Wrong product, mineral, weakest share or salvage for " + name + " " + state);
        h.assertTrue(ItemStack.matches(output, MachineItems.craft(output, input)), "Repeated preview changed " + name);
        return output;
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void pressedCompanionsProducePulleysSteamEnginesAndEjectors(GameTestHelper h) {
        var kelp = new ItemStack(Items.DRIED_KELP_BLOCK);
        check(h, "rope_pulley", IRON, 25, grid(1, AllBlocks.ANDESITE_CASING.asStack(),
            new ItemStack(Items.WHITE_WOOL), plate(IRON, 25)));
        check(h, "elevator_pulley", IRON, 15, grid(1, AllBlocks.BRASS_CASING.asStack(), kelp, plate(IRON, 15)));
        check(h, "hose_pulley", COPPER, 30, grid(1, AllBlocks.COPPER_CASING.asStack(), kelp, plate(COPPER, 30)));
        // The copper storage block is mandatory and must not be counted as another substitute.
        var block = MaterialPurity.set(new ItemStack(Items.COPPER_BLOCK), 90, Map.of(GOLD, 10));
        check(h, "steam_engine", GOLD, 20, grid(1, plate(GOLD, 20), AllItems.ANDESITE_ALLOY.asStack(), block));
        var cog = AllBlocks.COGWHEEL.asStack();
        MachineItems.initialize(cog);
        var worn = MachineItems.snapshot(cog);
        worn.putDouble("durability", .7 * worn.getDouble("maximum"));
        worn.putInt("grace", 37);
        CustomData.update(DataComponents.BLOCK_ENTITY_DATA, cog, tag -> tag.put(FaultBehaviour.KEY, worn));
        var ejector = check(h, "weighted_ejector", GOLD, 30,
            grid(1, plate(GOLD, 30), AllBlocks.DEPOT.asStack(), cog));
        var saved = MachineItems.snapshot(ejector);
        h.assertTrue(Math.abs(saved.getDouble("durability") / saved.getDouble("maximum") - .7) < 1e-9
            && saved.getInt("grace") == 37, "Plate substitution lost cogwheel wear or protection");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void harvesterWithoutWearKeepsOnlyItsRegularPlateRecipe(GameTestHelper h) {
        var a = AllItems.ANDESITE_ALLOY.asStack();
        var c = AllBlocks.ANDESITE_CASING.asStack();
        var level = h.getLevel();
        var recipes = level.getRecipeManager();
        var iron = AllItems.IRON_SHEET.asStack();
        var normal = grid(3, a, iron, a, a, iron.copy(), a, EMPTY, c, EMPTY);
        var sub = grid(3, a, plate(IRON, 30), a, a, plate(IRON, 15), a, EMPTY, c, EMPTY);
        var original = recipes.getRecipeFor(RecipeType.CRAFTING, normal, level).orElseThrow();
        h.assertTrue(original.id().equals(ResourceLocation.parse(ORIGINAL + "mechanical_harvester"))
            && recipes.getRecipeFor(RecipeType.CRAFTING, sub, level).isEmpty(),
            "Unsupported harvester lost its native recipe or accepted untracked stock");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void ploughRetainsWeakestPlateAfterBlockEntityRoundTrip(GameTestHelper h) {
        var a = AllItems.ANDESITE_ALLOY.asStack();
        var c = AllBlocks.ANDESITE_CASING.asStack();
        var plough = check(h, "mechanical_plough", IRON, 10, grid(3,
            plate(IRON, 20), plate(IRON, 10), plate(IRON, 30), a, a, a, EMPTY, c, EMPTY));
        var pos = new BlockPos(2, 2, 2);
        h.setBlock(pos, AllBlocks.MECHANICAL_PLOUGH.get());
        var machine = FaultGameTests.behaviour(h, pos);
        machine.restoreSnapshot(MachineItems.snapshot(plough));
        var dropped = AllBlocks.MECHANICAL_PLOUGH.asStack();
        machine.preserveOnDrop(dropped);
        h.assertTrue(ItemStack.matches(plough, dropped), "Plough lost its manufacturing penalty when dropped");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void valveHandleRetainsWeakestPlateAndWearThroughDyes(GameTestHelper h) {
        var a = AllItems.ANDESITE_ALLOY.asStack();
        var handle = check(h, "copper_valve_handle", COPPER, 20, grid(3,
            plate(COPPER, 30), plate(COPPER, 25), plate(COPPER, 20), EMPTY, a, EMPTY));
        var worn = MachineItems.snapshot(handle);
        worn.putDouble("durability", worn.getDouble("maximum") * .12);
        worn.putBoolean("jammed", true);
        CustomData.update(DataComponents.BLOCK_ENTITY_DATA, handle, tag -> tag.put(FaultBehaviour.KEY, worn));
        var red = craft(h, ORIGINAL + "red_valve_handle_from_other_valve_handle",
            grid(2, new ItemStack(Items.RED_DYE), handle));
        var original = craft(h, ORIGINAL + "copper_valve_handle_from_others", grid(1, red));
        h.assertTrue(worn.equals(MachineItems.snapshot(red)) && worn.equals(MachineItems.snapshot(original)),
            "Recoloring cleared the manufacturing penalty or repaired a valve handle");
        h.succeed();
    }

    private static CraftingInput saw(boolean calibrated, ItemStack top, ItemStack core) {
        var bushing = calibrated ? CreateFaults.BUSHING.toStack() : EMPTY;
        if (calibrated) CustomData.update(DataComponents.CUSTOM_DATA, bushing, t -> t.putInt("CreateFaultsPrecision", 90));
        return grid(3, EMPTY, top, EMPTY, plate(IRON, 12), core, plate(IRON, 25),
            bushing, AllBlocks.ANDESITE_CASING.asStack(), EMPTY);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void sawEdgesCannotReplaceTheHubOrMixPlateRecipes(GameTestHelper h) {
        var level = h.getLevel();
        for (boolean calibrated : List.of(false, true)) {
            var iron = new ItemStack(Items.IRON_INGOT);
            var name = (calibrated ? "calibrated_" : "") + "mechanical_saw_plates";
            check(h, name, IRON, 12, saw(calibrated, plate(IRON, 30), iron));
            var wrongHub = MaterialPurity.set(new ItemStack(Items.COPPER_INGOT), 70, Map.of(IRON, 30));
            for (var invalid : List.of(saw(calibrated, plate(IRON, 30), wrongHub),
                    saw(calibrated, AllItems.IRON_SHEET.asStack(), iron), saw(calibrated, wrongHub, iron),
                    saw(calibrated, plate(IRON, 9), iron))) {
                h.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, invalid, level).isEmpty(),
                    "Overlapping hub/edge recipes or missing plate requirements: " + name);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void plateIngredientKeepsItsFormOnTheWire(GameTestHelper h) {
        var level = h.getLevel();
        var recipe = level.getRecipeManager().byKey(ResourceLocation.parse(SUBSTITUTE + "fluid_valve")).orElseThrow();
        var input = recipe.value().getIngredients().stream()
            .filter(i -> i.isCustom() && i.getCustomIngredient() instanceof ByproductIngredient).findFirst().orElseThrow();
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
        try {
            Ingredient.CONTENTS_STREAM_CODEC.encode(buffer, input);
            var plate = Ingredient.CONTENTS_STREAM_CODEC.decode(buffer);
            h.assertTrue(!plate.isSimple() && plate.getItems().length > 0 && plate.test(plate(IRON, 10))
                && !plate.test(plate(IRON, 9)) && !plate.test(AllItems.IRON_SHEET.asStack()),
                "Plate lost its form or overlap protections during sync");
            for (var invalid : List.of(new ItemStack(Items.COPPER_INGOT), new ItemStack(Items.COPPER_BLOCK),
                    AllItems.COPPER_NUGGET.asStack(), CreateFaults.BUSHING.toStack())) {
                MaterialPurity.set(invalid, 70, Map.of(IRON, 30));
                h.assertTrue(!plate.test(invalid), "Plate accepted the wrong form " + invalid);
            }
        } finally { buffer.release(); }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    public static void fluidValveBasinPrefersAnIronSheetAndRejectsStaleLots(GameTestHelper h) {
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, AllBlocks.BASIN.get());
        h.runAtTickTime(5, () -> {
            BasinBlockEntity basin = h.getBlockEntity(pos);
            var inventory = basin.getInputInventory();
            var recipes = h.getLevel().getRecipeManager();
            var variant = recipes.byKey(ResourceLocation.parse(SUBSTITUTE + "fluid_valve")).orElseThrow().value();
            var normal = recipes.byKey(ResourceLocation.parse(ORIGINAL + "fluid_valve")).orElseThrow().value();
            var pipe = AllBlocks.FLUID_PIPE.asStack();
            var feed = plate(IRON, 20);
            var expected = check(h, "fluid_valve", IRON, 20, grid(2, pipe, feed));
            inventory.setStackInSlot(0, pipe.copy());
            inventory.setStackInSlot(1, feed.copy());
            h.assertTrue(BasinRecipe.match(basin, variant), "Basin rejected a compatible sheet");
            inventory.setStackInSlot(1, AllItems.COPPER_SHEET.asStack());
            h.assertTrue(!BasinRecipe.apply(basin, variant) && ItemStack.matches(inventory.getStackInSlot(0), pipe),
                "Stale recipe accepted a copper sheet without iron");
            inventory.setStackInSlot(1, feed.copy());
            inventory.setStackInSlot(2, AllItems.IRON_SHEET.asStack());
            h.assertTrue(BasinRecipe.match(basin, normal) && !BasinRecipe.match(basin, variant)
                && !BasinRecipe.apply(basin, variant) && ItemStack.matches(inventory.getStackInSlot(1), feed),
                "Real iron sheet lost priority");
            inventory.setStackInSlot(2, EMPTY);
            h.assertTrue(BasinRecipe.apply(basin, variant) && inventory.isEmpty()
                && ItemStack.matches(basin.getOutputInventory().getStackInSlot(0), expected),
                "Basin valve cost or quality differs from table crafting");
            h.succeed();
        });
    }
}
