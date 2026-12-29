package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.bag.Bags;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.logistics.*;
import dev.createfaults.precision.*;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.*;
import static dev.createfaults.api.Minerals.*;
import static dev.createfaults.precision.Metallurgy.Grade.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class MetallurgyGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2);
    @GameTest(template="empty", timeoutTicks=60, batch="native_multiblock")
    public static void rotatingDepotPreservesOnlyOneBag(GameTestHelper h) {
        var pos = new BlockPos(3,2,3);
        h.setBlock(pos,SortingDepot.BLOCK.get());
        DepotEntity depot=h.getBlockEntity(pos);
        var bag=Bags.PRODUCT.toStack();
        Bags.insert(bag,stock(Items.IRON_INGOT,15).copyWithCount(17),false);
        var expected=bag.copy();
        h.assertTrue(depot.install(bag),"Unable to install bag");
        h.setBlock(pos.below(), AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        h.runAfterDelay(6,()->{
            com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity bearing=h.getBlockEntity(pos.below());
            bearing.assemble();
            h.assertTrue(bearing.getMovedContraption()!=null, "Depot could not move");
            bearing.getMovedContraption().setAngle(90);
            bearing.disassemble();
            DepotEntity restored=h.getBlockEntity(pos);
            h.assertTrue(ItemStack.matches(restored.uninstall(),expected) && h.getLevel().getEntitiesOfClass(
                net.minecraft.world.entity.item.ItemEntity.class,new net.minecraft.world.phys.AABB(h.absolutePos(pos)).inflate(2),
                e -> Bags.isBag(e.getItem())).isEmpty(), "Bearing lost or copied a bag");
            h.succeed();
        });
    }

    @GameTest(template="empty", timeoutTicks=65)
    public static void vanillaHopperExtractsOnlyTheSelectedSteel(GameTestHelper h) {
        h.setBlock(POS,SortingDepot.BLOCK.get());
        DepotEntity depot=h.getBlockEntity(POS);
        var bag=Bags.PRODUCT.toStack();
        Bags.insert(bag,stock(Items.IRON_INGOT,5).copyWithCount(7),false);
        var selected=stock(Items.IRON_INGOT,11).copyWithCount(3);
        Bags.insert(bag,selected,false);
        depot.install(bag);
        depot.sample(stock(Items.IRON_INGOT,10));
        for(int i=0;i<4;i++) depot.cycle();
        h.setBlock(POS.below(),Blocks.HOPPER);
        h.runAtTickTime(46,()->{
            net.minecraft.world.level.block.entity.HopperBlockEntity hopper=h.getBlockEntity(POS.below());
            h.assertTrue(ItemStack.matches(hopper.getItem(0),selected) && hopper.getItem(1).isEmpty()
                && Bags.total(depot.uninstall())==7,"Hopper ignored steel filter or lost material");
            h.succeed();
        });
    }

    private static ItemStack stock(Item item, int carbon) {
        return MaterialPurity.set(new ItemStack(item), 100 - carbon, Map.of(COAL, carbon));
    }

    @GameTest(template="empty", timeoutTicks=40)
    public static void carbonIsAnAssayAndPackingIsLossless(GameTestHelper h) {
        var level = h.getLevel();
        var template = new ItemStack(Items.IRON_INGOT);
        int[] coal = {10,20,30,50};
        var grades = List.of(LOW, MEDIUM, HIGH, EXCESS);
        for (int i=0; i<4; i++) for (int v=-1; v<=1; v++) {
            var feed = stock(Items.RAW_IRON,coal[i]);
            var metal = Metallurgy.smelt(feed, template, v);
            int residual = coal[i]/2 + v;
            h.assertTrue(!Metallurgy.isSteel(feed) && Metallurgy.grade(metal)==grades.get(i)
                && MaterialPurity.get(metal)==100-residual && MaterialPurity.share(metal,COAL)==residual
                && ItemStack.matches(metal, Metallurgy.smelt(feed, metal, v))
                && Metallurgy.cookTime(feed,template,200)==200-coal[i], "Wrong smelting or repeated heat");
            var sheet = MachineItems.craft(AllItems.IRON_SHEET.asStack(),List.of(metal));
            h.assertTrue(Metallurgy.grade(sheet)==grades.get(i) && MaterialPurity.share(sheet,COAL)==residual,
                "Rolling changed the actual carbon share");
            var grid = CraftingInput.of(3,3,Collections.nCopies(9,metal));
            var packed = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level)
                .orElseThrow().value().assemble(grid,level.registryAccess());
            var one = CraftingInput.of(1,1,List.of(packed));
            var back = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,one,level)
                .orElseThrow().value().assemble(one,level.registryAccess());
            h.assertTrue(packed.is(Items.IRON_BLOCK) && ItemStack.matches(back,metal.copyWithCount(9)),
                "Storage must return nine unmodified units");
        }
        var slots = new ArrayList<ItemStack>();
        for (int i=0;i<9;i++) slots.add(MaterialPurity.set(new ItemStack(Items.IRON_INGOT),70,i<3 ? Map.of(REDSTONE,30) : Map.of()));
        h.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,CraftingInput.of(3,3,slots),level).isEmpty()
            && MachineItems.craft(new ItemStack(Items.IRON_BLOCK),slots).isEmpty(), "3 redstone roles became 9");
        var a=slots.getFirst();
        var b=slots.getLast();
        h.assertTrue(BlendComposition.distribute(a,3,b,6,List.of(new BlendComposition.Lot(a,70,3),
            new BlendComposition.Lot(b,70,6))).isEmpty(),"Blend granted six extra roles");
        h.assertTrue(!MaterialPurity.has(template), "Recipe template mutated");
        h.succeed();
    }

    @GameTest(template="empty", timeoutTicks=30)
    public static void machinePreferencesAreWeightedOnce(GameTestHelper h) {
        var high = stock(AllItems.IRON_SHEET.asItem(),15);
        var saw = MachineItems.craft(AllBlocks.MECHANICAL_SAW.asStack(),List.of(high.copyWithCount(3),new ItemStack(Items.IRON_INGOT)));
        var effects=StockEffects.read(MachineItems.snapshot(saw));
        h.assertTrue(effects.life()==105 && effects.toughness()==15, "Three of four parts expected " + effects);
        for (var entry : Map.of(AllBlocks.ROPE_PULLEY.asItem(),5,AllBlocks.MECHANICAL_DRILL.asItem(),15,
            Workstations.BLENDER_ITEM.get(),10).entrySet()) {
            var stock=stock(Items.IRON_INGOT,entry.getValue());
            var applied=MaterialPreferences.apply(new ItemStack(entry.getKey()), List.of(stock));
            h.assertTrue(applied.life() == (entry.getValue()==5?40:entry.getValue()==10?80:140),
                "Steel preference missing " + entry.getKey());
        }
        var copper=MaterialPurity.set(new ItemStack(Items.COPPER_BLOCK),85);
        h.assertTrue(MaterialPreferences.apply(AllBlocks.STEAM_ENGINE.asStack(),List.of(copper)).life()==60
            && MaterialPreferences.apply(AllBlocks.MECHANICAL_DRILL.asStack(),List.of(copper)).life()==0
            && MaterialPreferences.apply(AllBlocks.MECHANICAL_DRILL.asStack(),List.of(stock(Items.IRON_INGOT,20))).toughness()==-80,
            "Non-steel bonus leaked or excess penalty missing");
        h.succeed();
    }

    @GameTest(template="empty", timeoutTicks=125)
    public static void diamondChargeConsumesRealGemAndFivePureUnits(GameTestHelper h) {
        h.setBlock(POS, Workstations.BLENDER.get());
        h.setBlock(POS.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        CreativeMotorBlockEntity motor=h.getBlockEntity(POS.below());
        motor.generatedSpeed.setValue(256);
        MaterialStationEntity station=h.getBlockEntity(POS);
        var ports=station.inventory();
        var raw=MaterialPurity.set(new ItemStack(Items.RAW_IRON,5),100);
        var gem=MaterialPurity.set(new ItemStack(Items.DIAMOND),75);
        h.assertTrue(ports.insertItem(0,raw,false).isEmpty()
            && !ports.insertItem(1,MaterialPurity.set(gem.copy(),74),true).isEmpty()
            && ports.insertItem(1,gem,false).isEmpty() && station.targetPurity()==85, "Bad charge gate");
        h.runAtTickTime(99, () -> {
            var charge=station.take();
            h.assertTrue(charge.is(CreateFaults.CHARGE.get()) && charge.getCount()==5 && station.take().isEmpty()
                && !MaterialPurity.supports(charge) && MixtureFuel.ticks(charge)==0, "Bad feed or recovered diamond");
            var feed=new SingleRecipeInput(charge);
            for (var kind : List.of(RecipeType.SMELTING, RecipeType.BLASTING)) {
                var level=h.getLevel();
                var preview=level.getRecipeManager().getRecipeFor(kind, feed, level).orElseThrow()
                    .value().assemble(feed,level.registryAccess());
                h.assertTrue(preview.is(Items.IRON_INGOT) && preview.getCount()==1 && Metallurgy.grade(preview)==HIGH
                    && MaterialPurity.share(preview, DIAMOND)==8 && MaterialPurity.get(preview)==92,
                    "Bad diamond steel preview");
            }
            for (int v=-1;v<=1;v++) {
                var ingot=Metallurgy.smelt(charge,new ItemStack(Items.IRON_INGOT),v);
                h.assertTrue(Metallurgy.grade(ingot)==HIGH && MaterialPurity.share(ingot,DIAMOND)<10, "Gem substitution unlocked");
            }
            h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=55)
    public static void blockedDepotAndStalePortsCannotDuplicate(GameTestHelper h) {
        h.setBlock(POS, SortingDepot.BLOCK.get());
        h.setBlock(POS.above(), Blocks.FURNACE);
        AbstractFurnaceBlockEntity furnace=h.getBlockEntity(POS.above());
        DepotEntity depot=h.getBlockEntity(POS);
        var bag=Bags.PRODUCT.toStack();
        var metal=stock(Items.IRON_INGOT,10);
        for(int n=0;n<8;n++) Bags.insert(bag,metal.copyWithCount(64),false);
        var ports=depot.ports();
        h.assertTrue(depot.install(bag) && bag.isEmpty(), "Could not install product bag");
        furnace.setItem(2,stock(Items.IRON_INGOT,15).copyWithCount(3));
        h.runAtTickTime(12,()->{
            h.assertTrue(depot.fillSignal()==15 && furnace.getItem(2).getCount()==3
                && ports.extractItem(1,2,true).getCount()==2 && ports.extractItem(1,2,false).getCount()==2, "Full bag lost output");
        });
        h.runAtTickTime(26,()->{
            var saved=depot.saveWithFullMetadata(h.getLevel().registryAccess());
            depot.loadWithComponents(saved,h.getLevel().registryAccess());
            var removed=depot.uninstall();
            h.assertTrue(Bags.total(removed)==512 && furnace.getItem(2).getCount()==1
                && Bags.lots(removed).get(0).count()==510 && Bags.lots(removed).get(1).count()==2
                && Metallurgy.grade(Bags.lots(removed).get(1).stack())==HIGH && depot.uninstall().isEmpty(),
                "Partial commit on reload");
            Bags.setLocked(removed,0,true);
            depot.install(removed);
            h.assertTrue(ports.extractItem(1,64,false).getCount()==2 && ports.extractItem(1,64,false).isEmpty(),
                "Locked lot leaked into outlet");
            h.setBlock(POS,Blocks.AIR);
            h.assertTrue(ports.extractItem(1,64,false).isEmpty() && !ports.insertItem(0,metal,false).isEmpty(), "Stale port");
            h.succeed();
        });
    }
}
