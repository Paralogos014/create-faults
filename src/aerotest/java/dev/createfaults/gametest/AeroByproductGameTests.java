package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler.GroupedItems;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.StockEffects;
import net.createmod.catnip.math.Pointing;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.COPPER;
import static dev.createfaults.api.Minerals.GOLD;
import static dev.createfaults.api.Minerals.IRON;
import static dev.createfaults.api.Minerals.REDSTONE;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class AeroByproductGameTests {
    private static ItemStack substitute(ResourceLocation mineral, int percent) {
        var carrier = REDSTONE.equals(mineral) ? new ItemStack(Items.IRON_INGOT)
            : COPPER.equals(mineral) ? AllItems.IRON_SHEET.asStack() : AllItems.COPPER_SHEET.asStack();
        return MaterialPurity.set(carrier, 100 - percent, Map.of(mineral, percent));
    }

    private static void verify(GameTestHelper h, String id, ItemStack ordinary, ItemStack alternate,
                               ResourceLocation mineral, int percent) {
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        h.assertTrue(ordinary != null && alternate != null && ordinary.is(item) && alternate.is(item)
            && alternate.getCount() == ordinary.getCount(), "Changed output or count: " + id);
        var base = MachineItems.snapshot(ordinary);
        var low = MachineItems.snapshot(alternate);
        h.assertTrue(FaultBehaviour.validSnapshot(base) && FaultBehaviour.validSnapshot(low),
            "Untracked aircraft machine: " + id);
        var effects = StockEffects.read(low);
        h.assertTrue(StockEffects.read(base).role() == null && mineral.equals(effects.role())
            && effects.fraction() == percent && low.getInt("precision") <= percent
            && low.getDouble("maximum") < base.getDouble("maximum")
            && low.getDouble("robustness") < base.getDouble("robustness")
            && low.getInt("scrap_count") == 0, "Wrong alternate material: " + id + " " + low);
    }

    private static ItemStack craft(GameTestHelper h, String expected, int width, List<ItemStack> items) {
        var level = h.getLevel();
        var grid = CraftingInput.of(width, items.size() / width, items);
        var recipes = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(recipes.size() == 1 && recipes.getFirst().id().equals(ResourceLocation.parse(expected)),
            "Expected only " + expected + ", found " + recipes.stream().map(r -> r.id().toString()).toList());
        return recipes.getFirst().value().assemble(grid, level.registryAccess());
    }

    // Build the grids from the installed add-ons so changing an upstream pattern breaks this test.
    private static ItemStack compare(GameTestHelper h, String id, ResourceLocation mineral, String suffix, int count) {
        var original = h.getLevel().getRecipeManager().byKey(ResourceLocation.parse(id)).orElseThrow().value();
        var cells = original.getIngredients();
        int width = original instanceof ShapedRecipe shaped ? shaped.getWidth() : cells.size();
        var material = REDSTONE.equals(mineral) ? new ItemStack(Items.REDSTONE)
            : GOLD.equals(mineral) ? AllItems.GOLDEN_SHEET.asStack() : AllItems.IRON_SHEET.asStack();
        var normal = new ArrayList<ItemStack>();
        var alternate = new ArrayList<ItemStack>();
        int replaced = 0;
        for (var cell : cells) {
            if (cell.test(material)) {
                normal.add(material.copy());
                alternate.add(substitute(mineral, ++replaced == count ? 20 : 30));
            } else {
                var part = cell.isEmpty() ? ItemStack.EMPTY : cell.getItems()[0].copy();
                normal.add(part);
                alternate.add(part.copy());
            }
        }
        h.assertTrue(replaced == count, "Unexpected number of slots in " + id);
        String route = id.replace("aeronautics:", "aero:").replace(':', '_') + suffix;
        var primary = craft(h, id, width, normal);
        var secondary = craft(h, "create_faults:byproduct/" + route, width, alternate);
        verify(h, id, primary, secondary, mineral, 20);
        return secondary;
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void aircraftPlatesAndBurnerFuelUseSeparateRecipes(GameTestHelper h) {
        compare(h, "aeronautics:propeller_bearing", IRON, "", 1);
        compare(h, "aeronautics:steam_vent", GOLD, "", 1);
        compare(h, "aeronautics:adjustable_burner", IRON, "_iron", 4);
        compare(h, "aeronautics:adjustable_burner", REDSTONE, "", 1);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void simulatedAndOffroadPlateSubstitutesKeepMachineStats(GameTestHelper h) {
        for (var id : List.of("simulated:altitude_sensor", "simulated:auger_shaft", "simulated:red_portable_engine",
            "simulated:rope_winch", "offroad:rockcutting_wheel", "offroad:wheel_mount"))
            compare(h, id, IRON, "", 1);
        h.succeed();
    }

    private static ItemStack used(ItemStack stack, boolean jammed) {
        var input = stack.copyWithCount(1);
        var state = MachineItems.snapshot(input);
        state.putDouble("durability", state.getDouble("maximum") * .15);
        state.putBoolean("jammed", jammed);
        state.putInt("grace", jammed ? 0 : 73);
        CustomData.update(DataComponents.BLOCK_ENTITY_DATA, input, data -> data.put(FaultBehaviour.KEY, state));
        return input;
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void augerSwapsAndEngineDyeingKeepFullSubstituteState(GameTestHelper h) {
        var shaft = used(compare(h, "simulated:auger_shaft", IRON, "", 1), true);
        var before = MachineItems.snapshot(shaft);
        var cog = craft(h, "simulated:auger_cog_from_auger_shaft", 1, List.of(shaft));
        var back = craft(h, "simulated:auger_shaft_from_auger_cogwheel", 1, List.of(cog));
        h.assertTrue(cog.getCount() == 1 && ItemStack.matches(shaft, back)
            && before.equals(MachineItems.snapshot(cog)) && before.equals(MachineItems.snapshot(back)),
            "Auger swap changed lifetime, secondary role or jammed state");

        var red = used(compare(h, "simulated:red_portable_engine", IRON, "", 1), false);
        var state = MachineItems.snapshot(red);
        var blue = craft(h, "simulated:crafting/portable_engine_dyeing", 2, List.of(red, new ItemStack(Items.BLUE_DYE)));
        h.assertTrue(blue.is(BuiltInRegistries.ITEM.get(ResourceLocation.parse("simulated:blue_portable_engine")))
            && blue.getCount() == 1 && state.equals(MachineItems.snapshot(blue)),
            "Portable engine dyeing changed lifetime, secondary role or repair grace");
        h.succeed();
    }

    // Drive Create's actual mechanical crafting path with a 4x3 grid, including its mirrored layout.
    private static ItemStack cannon(GameTestHelper h, boolean mirror, ItemStack firstPlate, ItemStack secondPlate,
                                    ItemStack firstDust, ItemStack secondDust) {
        var center = new GroupedItems(AllBlocks.COGWHEEL.asStack());
        new GroupedItems(firstDust).mergeOnto(center, Pointing.DOWN);
        new GroupedItems(secondDust).mergeOnto(center, Pointing.UP);
        var kelp = new GroupedItems(new ItemStack(Items.DRIED_KELP_BLOCK));
        new GroupedItems(firstPlate).mergeOnto(kelp, Pointing.DOWN);
        new GroupedItems(secondPlate).mergeOnto(kelp, Pointing.UP);
        kelp.mergeOnto(center, mirror ? Pointing.LEFT : Pointing.RIGHT);
        var barrel = new GroupedItems(AllBlocks.FLUID_PIPE.asStack());
        var direction = mirror ? Pointing.RIGHT : Pointing.LEFT;
        new GroupedItems(AllBlocks.FLUID_PIPE.asStack()).mergeOnto(barrel, direction);
        barrel.mergeOnto(center, direction);
        return RecipeGridHandler.tryToApplyRecipe(h.getLevel(), center);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void mountedCannonRequiresOneCompleteRoleAndUsesItsLowestShare(GameTestHelper h) {
        var id = "aeronautics:mounted_potato_cannon";
        var plate = AllItems.COPPER_SHEET.asStack();
        var dust = new ItemStack(Items.REDSTONE);
        var copper = substitute(COPPER, 30);
        var redstone = substitute(REDSTONE, 30);
        var original = cannon(h, false, plate, plate, dust, dust);
        verify(h, id, original, cannon(h, false, plate, plate, redstone, substitute(REDSTONE, 20)), REDSTONE, 20);
        verify(h, id, original, cannon(h, true, substitute(COPPER, 20), copper, dust, dust), COPPER, 20);
        h.assertTrue(cannon(h, false, copper, plate, dust, dust) == null
            && cannon(h, false, copper, copper, redstone, redstone) == null
            && cannon(h, false, plate, plate, redstone, substitute(REDSTONE, 9)) == null,
            "Mechanical crafting accepted partial, combined or under-grade substitutes");
        h.succeed();
    }
}
