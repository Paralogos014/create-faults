package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.StockEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class StockEffectGameTests {
    private static ItemStack craft(GameTestHelper h, CraftingInput input) {
        var world = h.getLevel();
        var recipe = world.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, world).orElseThrow();
        return recipe.value().assemble(input, world.registryAccess());
    }

    private static ItemStack press(GameTestHelper h, Map<ResourceLocation,Integer> traces) {
        var shaft = AllBlocks.SHAFT.asStack();
        MachineItems.initialize(shaft);
        var state = MachineItems.snapshot(shaft);
        state.putDouble("durability", state.getDouble("maximum") * .7);
        state.putInt("grace", 27);
        CustomData.update(DataComponents.BLOCK_ENTITY_DATA, shaft, tag -> tag.put(FaultBehaviour.KEY, state));
        var iron = MaterialPurity.set(new ItemStack(Items.IRON_BLOCK), 70, traces);
        var input = CraftingInput.of(1, 3, List.of(shaft, AllBlocks.ANDESITE_CASING.asStack(), iron));
        var output = craft(h, input);
        var saved = MachineItems.snapshot(output);
        h.assertTrue(output.is(AllBlocks.MECHANICAL_PRESS.asItem()) && FaultBehaviour.validSnapshot(saved)
            && Math.abs(saved.getDouble("durability") / saved.getDouble("maximum") - .7) < 1e-9
            && saved.getInt("grace") == 27, "Lost shaft wear or protection " + saved);
        h.assertTrue(ItemStack.matches(output, MachineItems.craft(output, input)), "Repeated preview changed the press");
        return output;
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void equalGradeIronChangesPressStatsAndStillInheritsWear(GameTestHelper h) {
        var neutral = MachineItems.snapshot(press(h, Map.of()));
        h.assertTrue(StockEffects.read(neutral).equals(StockEffects.NONE), "Inert stock introduced a trait");
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, AllBlocks.MECHANICAL_PRESS.get());
        for (var id : List.of(REDSTONE, COPPER)) {
            var expected = id.equals(COPPER) ? new StockEffects(120,-60,null,100) : new StockEffects(-90,90,null,100);
            var result = MachineItems.snapshot(press(h, Map.of(id, 30)));
            h.assertTrue(StockEffects.read(result).equals(expected)
                && result.getInt("precision") == neutral.getInt("precision")
                && Math.abs(result.getDouble("maximum") / neutral.getDouble("maximum") - expected.lifetime()) < 1e-9
                && Math.abs(result.getDouble("robustness") / neutral.getDouble("robustness") - expected.robustness()) < 1e-9,
                "Companion effect changed grade or was applied twice " + result);
            var machine = FaultGameTests.behaviour(h, pos);
            machine.restoreSnapshot(result);
            var dropped = AllBlocks.MECHANICAL_PRESS.asStack();
            machine.preserveOnDrop(dropped);
            h.assertTrue(result.equals(MachineItems.snapshot(dropped)), "Trait or wear changed on drop " + machine.snapshot());
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void twoTracesSurviveSmeltingPackingUnpackingAndRolling(GameTestHelper h) {
        var world = h.getLevel();
        var traces = Map.of(REDSTONE, 20, COPPER, 10);
        var raw = MaterialPurity.set(new ItemStack(Items.RAW_IRON), 70, traces);
        var feed = new SingleRecipeInput(raw);
        var smelt = world.getRecipeManager().getRecipeFor(RecipeType.SMELTING, feed, world).orElseThrow();
        var ingot = smelt.value().assemble(feed, world.registryAccess());
        var packed = craft(h, CraftingInput.of(3, 3, java.util.Collections.nCopies(9, ingot)));
        var units = craft(h, CraftingInput.of(1, 1, List.of(packed)));
        var plate = MachineItems.craft(AllItems.IRON_SHEET.asStack(), List.of(units.copyWithCount(1)));
        h.assertTrue(ingot.is(Items.IRON_INGOT) && packed.is(Items.IRON_BLOCK) && units.getCount() == 9, "Wrong metal form");
        for (var stage : List.of(ingot, packed, units, plate)) {
            h.assertTrue(MaterialPurity.get(stage) == 70 && MaterialPurity.impurities(stage).equals(traces)
                && StockEffects.of(stage).equals(new StockEffects(-20,40,null,100)), "Altered composition " + stage);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void partsCarryWeightedTraitsAndRefiningConsumesTraces(GameTestHelper h) {
        var a = MaterialPurity.set(new ItemStack(Items.IRON_INGOT, 2), 70, Map.of(COPPER, 30));
        var b = MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 70, Map.of(REDSTONE, 30));
        var blended = MaterialPurity.transfer(new ItemStack(Items.IRON_BLOCK), List.of(a,b));
        h.assertTrue(MaterialPurity.impurities(blended).equals(Map.of(COPPER,20,REDSTONE,10)), "Wrong weights");
        var whisk = MachineItems.craft(AllItems.WHISK.asStack(), List.of(a,b));
        var mixer = MachineItems.craft(AllBlocks.MECHANICAL_MIXER.asStack(), List.of(whisk));
        var expected = new StockEffects(50,-10,null,100);
        h.assertTrue(StockEffects.of(whisk).equals(expected) && StockEffects.read(MachineItems.snapshot(mixer)).equals(expected),
            "Part lost or amplified the weighted traits");
        MaterialPurity.set(blended, 85);
        h.assertTrue(MaterialPurity.impurities(blended).equals(Map.of(COPPER,10,REDSTONE,5)), "Refining grew a trace");
        MaterialPurity.set(blended, 100);
        h.assertTrue(StockEffects.of(blended).equals(StockEffects.NONE), "Fully refined stock retained traits");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void extensionTraitsAndInvalidLegacyDataAreBounded(GameTestHelper h) {
        var unknown = ResourceLocation.parse("test_minerals:missing");
        var tin = ResourceLocation.parse("test_minerals:tin");
        if (Minerals.profile(tin) == null) Minerals.register(tin, new Profile(80, 1,-2,List.of(IRON)));
        Minerals.registerForm(tin, ResourceLocation.parse("test_minerals:tin_ingot"), Form.UNIT);
        Minerals.addCompanion(tin, COPPER);
        h.assertTrue(Minerals.profile(tin).companions().containsAll(List.of(IRON,COPPER)), "Registration failed");
        var traces = Map.of(tin,20,unknown,10);
        var lot = MaterialPurity.set(new ItemStack(Items.IRON_INGOT),70,traces);
        h.assertTrue(StockEffects.of(lot).equals(new StockEffects(20,-40,null,100))
            && MaterialPurity.impurities(lot).equals(traces), "Missing extension affected known traits");
        CustomData.update(DataComponents.CUSTOM_DATA, lot, tag -> tag.putInt(MaterialPurity.KEY, 71));
        h.assertTrue(MaterialPurity.impurities(lot).isEmpty() && StockEffects.of(lot).equals(StockEffects.NONE),
            "Overfull stock granted active traits");
        for (var invalid : List.of(Map.of(IRON,10),Map.of(tin,31),Map.of(COPPER,-1))) {
            try {
                MaterialPurity.set(lot,70,invalid);
                throw new AssertionError("Accepted impossible assay " + invalid);
            } catch (IllegalArgumentException expected) { }
        }
        h.succeed();
    }
}
