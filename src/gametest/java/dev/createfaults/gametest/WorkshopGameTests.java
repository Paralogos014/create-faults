package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.belt.transport.TransportedItemStack;
import com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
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
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.ArrayList;
import java.util.List;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class WorkshopGameTests {
    private static final BlockPos POS = new BlockPos(2,2,2);
    private static final ItemStack EMPTY = ItemStack.EMPTY;

    private static ItemStack craft(GameTestHelper h, String id, int width, ItemStack... items) {
        var input=CraftingInput.of(width,items.length/width,List.of(items));
        var match=h.getLevel().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,h.getLevel()).orElseThrow();
        h.assertTrue(match.id().equals(ResourceLocation.parse(id)), "Wrong recipe selected for "+id+" found "+match.id());
        return match.value().assemble(input,h.getLevel().registryAccess());
    }

    private static ItemStack blanks(GameTestHelper h, int purity) {
        var copper=MaterialPurity.set(new ItemStack(Items.COPPER_INGOT),purity);
        var blanks=craft(h,"create_faults:bearing_blank",2,copper,EMPTY,EMPTY,copper.copy());
        h.assertTrue(blanks.getCount()==2 && MaterialPurity.get(blanks)==purity, "Blank did not inherit copper grade");
        return blanks;
    }

    private static ItemStack press(GameTestHelper h, ItemStack blank) {
        MechanicalPressBlockEntity press=h.getBlockEntity(POS);
        var output=new ArrayList<ItemStack>();
        var stack=new TransportedItemStack(blank.copyWithCount(1));
        h.assertTrue(press.tryProcessOnBelt(stack,output,true) && output.isEmpty(),"Preview created a product");
        h.assertTrue(press.tryProcessOnBelt(stack,output,false) && output.size()==1,"No pressed bushing");
        var product=output.getFirst();
        h.assertTrue(product.is(CreateFaults.BUSHING.get()) && MaterialPurity.get(product)==MaterialPurity.get(blank),
            "Press changed purity or item");
        return product;
    }

    @GameTest(template="empty",timeoutTicks=50)
    public static void survivalRecipesBootstrapHighPrecisionWithoutRestoringWear(GameTestHelper h) {
        h.setBlock(POS,AllBlocks.MECHANICAL_PRESS.get());
        h.runAtTickTime(5,()->{
            var shaft=MachineItems.craft(AllBlocks.SHAFT.asStack(),List.of());
            var parent=shaft.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();
            var state=parent.getCompound(FaultBehaviour.KEY);
            state.putDouble("durability",state.getDouble("maximum")*.7);
            shaft.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(parent));
            var casing=AllBlocks.ANDESITE_CASING.asStack();
            var iron=MaterialPurity.set(new ItemStack(Items.IRON_BLOCK),100);
            var first=craft(h,"create:crafting/kinetics/mechanical_press",1,shaft,casing,iron);
            var stock=blanks(h,100);
            var hand=craft(h,"create_faults:precision_bushing",1,stock);
            h.assertTrue(Precision.of(first)<=15 && Precision.of(hand)<=15,"Hand manufacturing starts too high");
            var fault=FaultGameTests.behaviour(h,POS);
            var machine=first;
            var grades=new ArrayList<Integer>();
            grades.add(Precision.of(machine));
            for(int i=0;i<12;i++) {
                var old=MachineItems.snapshot(machine);
                fault.restoreSnapshot(old);
                var bushing=press(h,stock);
                h.assertTrue(Precision.of(bushing)>Precision.of(hand),"Press failed to beat hand finishing");
                var part=ItemStack.parse(h.getLevel().registryAccess(),bushing.save(h.getLevel().registryAccess())).orElseThrow();
                var next=craft(h,"create_faults:calibrated_mechanical_press",2,EMPTY,shaft,part,casing,EMPTY,iron);
                var fresh=MachineItems.snapshot(next);
                h.assertTrue(Math.abs(fresh.getDouble("durability")/fresh.getDouble("maximum")-.7)<1e-10,
                    "Precision upgrade repaired a worn shaft");
                if(Precision.of(next)==Precision.of(machine)) break;
                h.assertTrue(Precision.of(next)>Precision.of(machine) && fresh.getDouble("maximum")>old.getDouble("maximum")
                    && fresh.getDouble("robustness")>old.getDouble("robustness"),"Manufacturing regressed");
                machine=next;
                grades.add(Precision.of(machine));
            }
            h.assertTrue(Precision.of(machine)==97,"Could not reach high precision through production "+grades);
            CreateFaults.LOGGER.info("FAULTS_WORKSHOP_PROGRESSION grades={} handBushing={} inherited=70%",grades,Precision.of(hand));
            h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=40)
    public static void naturalCopperReachesBothStationsBeforePurification(GameTestHelper h) {
        h.setBlock(POS, AllBlocks.MECHANICAL_PRESS.get());
        h.runAtTickTime(5,()->{
            var stock=blanks(h,60);
            var shaft=AllBlocks.SHAFT.asStack();
            var casing=AllBlocks.ANDESITE_CASING.asStack();
            var iron=MaterialPurity.set(new ItemStack(Items.IRON_BLOCK),60);
            var machine=craft(h,"create:crafting/kinetics/mechanical_press",1,shaft,casing,iron);
            var fault=FaultGameTests.behaviour(h,POS);
            ItemStack seat=EMPTY;
            for(int i=0;i<14;i++) {
                fault.restoreSnapshot(MachineItems.snapshot(machine));
                seat=press(h,stock);
                if(Precision.of(seat)>=73) break;
                machine=craft(h,"create_faults:calibrated_mechanical_press",2,EMPTY,shaft,seat,casing,EMPTY,iron);
            }
            var copper=new ItemStack(Items.COPPER_INGOT);
            var ingot=new ItemStack(Items.IRON_INGOT);
            var cog=AllBlocks.COGWHEEL.asStack();
            var alloy=com.simibubi.create.AllItems.ANDESITE_ALLOY.asStack();
            var purifier=craft(h,"create_faults:purifier",3,copper,shaft,copper,cog,casing,cog,seat,alloy,EMPTY);
            var blender=craft(h,"create_faults:blender",3,cog,shaft,cog,ingot,casing,ingot,seat,alloy,EMPTY);
            h.assertTrue(Precision.of(purifier)>=70 && Precision.of(blender)>=70,"Stations need inaccessible materials");
            CreateFaults.LOGGER.info("FAULTS_STATIONS_UNLOCK purity=60 bushing={} machine={}", Precision.of(seat),Precision.of(blender));
            h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=40)
    public static void extraOutputRequiresQualifiedPressAndFinishedPart(GameTestHelper h) {
        h.setBlock(POS,AllBlocks.MECHANICAL_PRESS.get());
        h.runAtTickTime(5,()->{
            var fault=FaultGameTests.behaviour(h,POS);
            var state=fault.snapshot();
            var stock=blanks(h,100);
            for(int grade:new int[]{79,100}) {
                state.putInt("precision",grade);
                fault.restoreSnapshot(state);
                int extra=0;
                for(int i=0;i<256;i++) {
                    var product=press(h,stock);
                    h.assertTrue(product.getCount()<=2,"Bonus multiplied itself");
                    extra+=product.getCount()-1;
                }
                h.assertTrue(grade==79 ? extra==0 : extra>0 && extra<256,"Bonus threshold failed at "+grade+" count "+extra);
                CreateFaults.LOGGER.info("FAULTS_WORKSHOP_BONUS precision={} rolls=256 extra={}",grade,extra);
            }
            h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=30)
    public static void legacyPrecisionKeepsOldStatsAndIncompleteNewRecordsStop(GameTestHelper h) {
        h.setBlock(POS,AllBlocks.MECHANICAL_PRESS.get());
        var f=FaultGameTests.behaviour(h,POS);
        var saved=f.snapshot();
        saved.putInt("precision",88);
        saved.putInt("grace",73);
        saved.putDouble("durability",45.5);
        saved.putBoolean("jammed",true);
        f.restoreSnapshot(saved);
        h.assertTrue(f.precision()==88 && f.snapshot().equals(saved),"Lost grade on restore");
        var legacy=saved.copy();
        legacy.remove("precision");
        h.assertTrue(!FaultBehaviour.validSnapshot(legacy),"Untagged version 2 treated as legacy");
        legacy.putInt("version",1);
        f.restoreSnapshot(legacy);
        h.assertTrue(f.precision()==50 && f.snapshot().equals(legacy),"Legacy wear or calibration was rewritten");
        saved.putInt("precision",101);
        h.assertTrue(!FaultBehaviour.validSnapshot(saved),"Out-of-range precision accepted");
        h.succeed();
    }
}
