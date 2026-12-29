package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.data.FaultProfiles;
import dev.createfaults.core.PrecisionRules;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.gametest.*;
import java.util.List;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class AeroCraftingGameTests {
    @GameTest(template="empty",timeoutTicks=30)
    public static void flightMachinesGradeRealMetalAndIgnoreSubstitutes(GameTestHelper h) {
        for (String id : List.of("aeronautics:propeller_bearing","simulated:auger_shaft","offroad:wheel_mount",
            "simulated:rope_winch","offroad:rockcutting_wheel","aeronautics:steam_vent")) {
            var machine = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)));
            int coal=id.endsWith("winch")?5:id.endsWith("wheel")?15:10;
            boolean vent=id.endsWith("vent");
            var feed=vent ? dev.createfaults.precision.MaterialPurity.set(new ItemStack(Items.COPPER_BLOCK),95)
                : dev.createfaults.precision.MaterialPurity.set(com.simibubi.create.AllItems.IRON_SHEET.asStack(),100-coal,
                    java.util.Map.of(dev.createfaults.api.Minerals.COAL,coal));
            var item=MachineItems.craft(machine,List.of(feed));
            var effects=dev.createfaults.precision.StockEffects.read(MachineItems.snapshot(item));
            h.assertTrue(effects.life()==(vent?60:coal==5?40:coal==15?140:80), "Missing machine preference " + id + " " + effects);
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=30)
    public static void aircraftSuiteItemsUseOwnFixedRobustnessAndInheritedWear(GameTestHelper h) {
        var input=AllBlocks.SHAFT.asStack();MachineItems.initialize(input);
        var state=MachineItems.snapshot(input);state.putDouble("durability",state.getDouble("maximum")*.7);
        state.putBoolean("jammed",true);state.putInt("grace",73);
        var parent=input.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();parent.put(FaultBehaviour.KEY,state);
        input.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(parent));
        for(String id:List.of("aeronautics:adjustable_burner","aeronautics:steam_vent","aeronautics:andesite_propeller","simulated:analog_transmission","offroad:wheel_mount")) {
            var block=BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
            var recipe=new ShapelessRecipe("",CraftingBookCategory.MISC,new ItemStack(block),NonNullList.of(Ingredient.EMPTY,Ingredient.of(input.getItem())));
            var output=recipe.assemble(CraftingInput.of(1,1,List.of(input)),h.getLevel().registryAccess());
            var snapshot=MachineItems.snapshot(output);var profile=FaultProfiles.resolve(block,null,null);
            h.assertTrue(FaultBehaviour.validSnapshot(snapshot)&&output.isBarVisible(),"Missing crafted aircraft lifetime: "+id);
            int p=snapshot.getInt("precision");
            h.assertTrue(p>0 && p<=15 && snapshot.getDouble("maximum")==profile.maximum()*PrecisionRules.lifetime(p)
                && snapshot.getDouble("robustness")==profile.robustness()*PrecisionRules.robustness(p),"Unexpected aircraft manufacturing attributes: "+id);
            h.assertTrue(Math.abs(snapshot.getDouble("durability")/snapshot.getDouble("maximum")-.7)<1e-10&&snapshot.getBoolean("jammed")&&snapshot.getInt("grace")==73,"Aircraft craft reset inherited state: "+id);
        }
        h.succeed();
    }
}
