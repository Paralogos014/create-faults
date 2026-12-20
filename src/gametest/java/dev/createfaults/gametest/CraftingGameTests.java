package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import com.simibubi.create.content.kinetics.deployer.*;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import com.simibubi.create.content.kinetics.belt.transport.TransportedItemStack;
import com.simibubi.create.content.kinetics.belt.behaviour.TransportedItemStackHandlerBehaviour;
import com.simibubi.create.content.logistics.depot.*;
import com.simibubi.create.content.processing.basin.*;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe;
import com.simibubi.create.foundation.recipe.RecipeApplier;
import dev.createfaults.integration.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class CraftingGameTests {
    private static ResourceLocation id(String path) {return ResourceLocation.fromNamespaceAndPath("create_faults_crafting",path);}
    private static net.minecraft.server.level.ServerPlayer player(GameTestHelper h) {
        return net.neoforged.neoforge.common.util.FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"CraftTest"));
    }
    private static ItemStack sample(ItemStack stack,double maximum,double current) {
        MachineItems.initialize(stack); var state=MachineItems.snapshot(stack);
        if(state.isEmpty()) throw new AssertionError("Unsupported fixture "+stack);
        state.putDouble("maximum",maximum); state.putDouble("durability",current); write(stack,state); return stack;
    }
    private static void write(ItemStack stack,CompoundTag state) {
        var data=stack.get(DataComponents.BLOCK_ENTITY_DATA).copyTag(); data.put(FaultBehaviour.KEY,state);
        stack.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(data));
    }
    private static ItemStack b(){return sample(AllBlocks.SHAFT.asStack(),500,400);}
    private static ItemStack c(){return sample(AllBlocks.COGWHEEL.asStack(),1000,700);}
    private static ItemStack outputTemplate(){
        var output=AllBlocks.MECHANICAL_PRESS.asStack(); var data=new CompoundTag(); var quality=new CompoundTag();
        data.putString("id","create:mechanical_press"); quality.putString("material",id("sample").toString());
        quality.putInt("precision",50);
        data.put(FaultBehaviour.QUALITY,quality); output.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(data)); return output;
    }
    private static CraftingRecipe recipe(GameTestHelper h) {return (CraftingRecipe)h.getLevel().getRecipeManager().byKey(id("inherit_crafting")).orElseThrow().value();}
    private static CraftingInput input(ItemStack b,ItemStack c){return CraftingInput.of(3,1,List.of(b,c,new ItemStack(Items.PAPER)));}
    private static void expected(GameTestHelper h,ItemStack output,double current) {
        var state=MachineItems.snapshot(output);
        h.assertTrue(FaultBehaviour.validSnapshot(state),"Crafted output missing a valid snapshot: "+state);
        h.assertTrue(state.getDouble("maximum")==2000 && Math.abs(state.getDouble("durability")-current)<1e-8,"Wrong inherited lifetime: "+state);
        h.assertTrue(state.getDouble("robustness")==2,"Output did not use its own fixed manufacturing robustness");
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void exactUserExampleAndPreviewDoNotMutateInputs(GameTestHelper h) {
        var b=b();var c=c();var beforeB=MachineItems.snapshot(b);var beforeC=MachineItems.snapshot(c);
        var recipe=recipe(h);
        for(int i=0;i<3;i++) expected(h,recipe.assemble(input(b,c),h.getLevel().registryAccess()),1400);
        h.assertTrue(MachineItems.snapshot(b).equals(beforeB)&&MachineItems.snapshot(c).equals(beforeC),"Preview modified ingredients");
        h.assertTrue(MachineItems.snapshot(recipe.getResultItem(h.getLevel().registryAccess())).isEmpty(),"Shared recipe template was mutated");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void redstoneCrafterConsumesAndEjectsInheritedMachine(GameTestHelper h) {
        var pos=new BlockPos(2,2,2);h.setBlock(pos,Blocks.CRAFTER);
        var state=h.getBlockState(pos);var front=state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.ORIENTATION).front();
        h.setBlock(pos.relative(front),Blocks.CHEST);
        net.minecraft.world.level.block.entity.CrafterBlockEntity crafter=h.getBlockEntity(pos);
        crafter.setItem(0,b());crafter.setItem(1,c());crafter.setItem(2,new ItemStack(Items.PAPER));
        try {
            var method=net.minecraft.world.level.block.CrafterBlock.class.getDeclaredMethod("dispenseFrom",net.minecraft.world.level.block.state.BlockState.class,net.minecraft.server.level.ServerLevel.class,BlockPos.class);
            method.setAccessible(true);method.invoke(Blocks.CRAFTER,state,h.getLevel(),h.absolutePos(pos));
        } catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
        net.minecraft.world.level.block.entity.ChestBlockEntity chest=h.getBlockEntity(pos.relative(front));
        expected(h,chest.getItem(0),1400);h.assertTrue(crafter.isEmpty(),"Automatic crafter did not consume inputs");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void singleInputAndSmithingRecipesInheritWear(GameTestHelper h) {
        var stone=new StonecutterRecipe("",Ingredient.of(AllBlocks.COGWHEEL.asItem()),outputTemplate());
        var cooking=new SmeltingRecipe("",CookingBookCategory.MISC,Ingredient.of(AllBlocks.COGWHEEL.asItem()),outputTemplate(),0,1);
        var smithing=new SmithingTransformRecipe(Ingredient.of(Items.PAPER),Ingredient.of(AllBlocks.SHAFT.asItem()),Ingredient.of(AllBlocks.COGWHEEL.asItem()),outputTemplate());
        expected(h,stone.assemble(new SingleRecipeInput(c()),h.getLevel().registryAccess()),1400);
        expected(h,cooking.assemble(new SingleRecipeInput(c()),h.getLevel().registryAccess()),1400);
        expected(h,smithing.assemble(new SmithingRecipeInput(new ItemStack(Items.PAPER),b(),c()),h.getLevel().registryAccess()),1400);h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void millstoneAndCrusherCaptureBeforeConsumption(GameTestHelper h) {
        var millPos=new BlockPos(2,1,2);h.setBlock(millPos,AllBlocks.MILLSTONE.get());
        var crushPos=new BlockPos(4,1,2);h.setBlock(crushPos,AllBlocks.CRUSHING_WHEEL_CONTROLLER.get());
        h.runAtTickTime(5,()->{
            com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity mill=h.getBlockEntity(millPos);
            mill.inputInv.setStackInSlot(0,c());
            invoke(mill,"process");expected(h,mill.outputInv.getStackInSlot(0),1400);
            h.assertTrue(mill.inputInv.getStackInSlot(0).isEmpty(),"Millstone did not consume input");
            com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity crusher=h.getBlockEntity(crushPos);
            crusher.inventory.setStackInSlot(0,c().copyWithCount(3));invoke(crusher,"applyRecipe");
            int count=0;
            for(int i=0;i<crusher.inventory.getSlots();i++) {var stack=crusher.inventory.getStackInSlot(i);if(!stack.isEmpty()){expected(h,stack,1400);count+=stack.getCount();}}
            h.assertTrue(count==3,"Crusher changed batch size: "+count);h.succeed();
        });
    }
    private static void invoke(Object target,String name) {
        try {var method=target.getClass().getDeclaredMethod(name);method.setAccessible(true);method.invoke(target);}
        catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void spoutConsumesFluidWithoutRenewingMachine(GameTestHelper h) {
        var input=c();var water=new net.neoforged.neoforge.fluids.FluidStack(net.minecraft.world.level.material.Fluids.WATER,500);
        expected(h,com.simibubi.create.content.fluids.spout.FillingBySpout.fillItem(h.getLevel(),250,input,water),1400);
        h.assertTrue(input.isEmpty()&&water.getAmount()==250,"Spout consumption changed");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void nestedAndFailedProcessingNeverLeaksWearIntoNextCraft(GameTestHelper h) {
        MachineItems.withInputs(List.of(b()),()->{
            expected(h,MachineItems.withInputs(List.of(c()),()->MachineItems.processResults(List.of(outputTemplate())).getFirst()),1400);
            expected(h,MachineItems.processResults(List.of(outputTemplate())).getFirst(),1600);return null;
        });
        try {MachineItems.withInputs(List.of(c()),()->{throw new IllegalStateException("intentional failed recipe");});}
        catch(IllegalStateException expected){}
        expected(h,MachineItems.processResults(List.of(outputTemplate())).getFirst(),2000);h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void craftedBeltConnectorHasLifetimeAndInheritsWeakestPart(GameTestHelper h) {
        var belt=MachineItems.craft(com.simibubi.create.AllItems.BELT_CONNECTOR.asStack(),List.of(b(),c()));
        var snapshot=MachineItems.snapshot(belt);
        h.assertTrue(FaultBehaviour.validSnapshot(snapshot)&&belt.isBarVisible(),"New belt connector has no lifetime");
        h.assertTrue(Math.abs(snapshot.getDouble("durability")/snapshot.getDouble("maximum")-.7)<1e-10,"Belt connector renewed input lifetime");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void shiftClickCraftingKeepsBothOutputsAtSeventyPercent(GameTestHelper h) {
        var pos=new BlockPos(2,1,2);h.setBlock(pos,Blocks.CRAFTING_TABLE);
        var player=player(h);
        var menu=new CraftingMenu(1,player.getInventory(),ContainerLevelAccess.create(h.getLevel(),h.absolutePos(pos)));
        var b=b(); b.setCount(2);var c=c();c.setCount(2);
        menu.getSlot(1).set(b);menu.getSlot(2).set(c);menu.getSlot(3).set(new ItemStack(Items.PAPER,2));
        expected(h,menu.getSlot(0).getItem(),1400);
        menu.clicked(0,0,ClickType.QUICK_MOVE,player);
        int count=0;
        for(var stack:player.getInventory().items) if(stack.is(AllBlocks.MECHANICAL_PRESS.asItem())) {expected(h,stack,1400);count+=stack.getCount();}
        h.assertTrue(count==2,"Shift click did not produce exactly two inherited machines: "+count);
        h.assertTrue(menu.getSlot(1).getItem().isEmpty()&&menu.getSlot(2).getItem().isEmpty(),"Crafting did not consume the inputs");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void mechanicalCrafterGridUsesTheSameMinimum(GameTestHelper h) {
        var group=new RecipeGridHandler.GroupedItems(c());
        new RecipeGridHandler.GroupedItems(b()).mergeOnto(group,net.createmod.catnip.math.Pointing.RIGHT);
        new RecipeGridHandler.GroupedItems(new ItemStack(Items.PAPER)).mergeOnto(group,net.createmod.catnip.math.Pointing.UP);
        expected(h,RecipeGridHandler.tryToApplyRecipe(h.getLevel(),group),1400);h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void basinUsesConsumedIngredientsAndIgnoresUnusedWornStock(GameTestHelper h) {
        var pos=new BlockPos(2,1,2);h.setBlock(pos,AllBlocks.BASIN.get());
        h.runAtTickTime(5,()->{
            BasinBlockEntity basin=h.getBlockEntity(pos);
            basin.getInputInventory().setStackInSlot(0,b());basin.getInputInventory().setStackInSlot(1,c());
            var unrelated=sample(AllBlocks.MECHANICAL_PRESS.asStack(),2000,20);
            basin.getInputInventory().setStackInSlot(2,unrelated);
            var recipe=h.getLevel().getRecipeManager().byKey(id("inherit_mixing")).orElseThrow().value();
            h.assertTrue(BasinRecipe.match(basin,recipe),"Basin did not match fixture");
            h.assertTrue(basin.getInputInventory().getStackInSlot(0).getCount()==1,"Basin matching consumed ingredients");
            h.assertTrue(BasinRecipe.apply(basin,recipe),"Basin processing failed");
            expected(h,basin.getOutputInventory().getStackInSlot(0),1400);
            h.assertTrue(basin.getInputInventory().getStackInSlot(2)==unrelated,"Unused worn stock was consumed");h.succeed();
        });
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void tooltipBarAndItemSaveAgreeWithCraftedState(GameTestHelper h) {
        var output=recipe(h).assemble(input(b(),c()),h.getLevel().registryAccess());
        var restored=ItemStack.parse(h.getLevel().registryAccess(),output.save(h.getLevel().registryAccess())).orElseThrow();
        expected(h,restored,1400);
        h.assertTrue(restored.isBarVisible()&&restored.getBarWidth()==9,"Item bar does not show 70% lifetime");
        h.assertTrue(!restored.isDamageableItem(),"Machine uses vanilla tool damage and can be anvil-repaired");
        var lines=restored.getTooltipLines(Item.TooltipContext.of(h.getLevel()),h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL),TooltipFlag.Default.NORMAL);
        h.assertTrue(lines.stream().anyMatch(line->line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t && t.getKey().equals("create_faults.item.durability") && Arrays.equals(t.getArgs(),new Object[]{"1400.0","2000.0","70.0"})),"Actual tooltip event did not include durability and percentage");
        h.assertTrue(lines.stream().anyMatch(line->line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t && t.getKey().equals("create_faults.goggles.robustness")),"Tooltip omitted robustness");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=50)
    public static void placementStartsAtCraftedWearAndNeverChangesRobustness(GameTestHelper h) {
        var pos=new BlockPos(2,2,2);h.setBlock(pos.below(),Blocks.STONE);
        var output=recipe(h).assemble(input(b(),c()),h.getLevel().registryAccess());
        var expected=MachineItems.snapshot(output);var player=player(h);player.setItemInHand(InteractionHand.MAIN_HAND,output);
        var support=h.absolutePos(pos.below());
        var result=((BlockItem)output.getItem()).useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(support).add(0,.5,0),Direction.UP,support,false)));
        h.assertTrue(result.consumesAction(),"Real BlockItem placement failed");
        var fault=FaultGameTests.behaviour(h,pos);h.assertTrue(expected.equals(fault.snapshot()),"Placement reset crafted state");
        h.runAtTickTime(25,()->{h.assertTrue(fault.state().durability()<1400&&fault.state().robustness()==2,"Passive wear changed fixed robustness or increased lifetime");h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void upgradingAgainPreservesRatioFaultAndUsedGrace(GameTestHelper h) {
        var c=c();var state=MachineItems.snapshot(c);state.putBoolean("jammed",true);state.putInt("grace",73);write(c,state);
        var first=recipe(h).assemble(input(b(),c),h.getLevel().registryAccess());expected(h,first,1400);
        var second=MachineItems.craft(AllBlocks.MECHANICAL_MIXER.asStack(),List.of(first,AllBlocks.SHAFT.asStack()));
        var saved=MachineItems.snapshot(second);
        h.assertTrue(Math.abs(saved.getDouble("durability")/saved.getDouble("maximum")-.7)<1e-10,"Repeated upgrade renewed lifetime");
        h.assertTrue(saved.getBoolean("jammed")&&saved.getInt("grace")==73,"Upgrade erased fault or refreshed protection");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void malformedIngredientStaysQuarantinedAfterCrafting(GameTestHelper h) {
        var broken=b();var state=MachineItems.snapshot(broken);state.remove("grace");write(broken,state);
        var result=recipe(h).assemble(input(broken,c()),h.getLevel().registryAccess());
        h.assertTrue(state.equals(MachineItems.snapshot(result))&&!FaultBehaviour.validSnapshot(MachineItems.snapshot(result)),"Crafting laundered malformed machine data");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=30)
    public static void pristineCraftsStackAndExistingItemsDoNotReinitialize(GameTestHelper h) {
        var first=recipe(h).assemble(input(AllBlocks.SHAFT.asStack(),AllBlocks.COGWHEEL.asStack()),h.getLevel().registryAccess());
        var second=recipe(h).assemble(input(AllBlocks.SHAFT.asStack(),AllBlocks.COGWHEEL.asStack()),h.getLevel().registryAccess());
        expected(h,first,2000);h.assertTrue(ItemStack.isSameItemSameComponents(first,second),"Identical fresh machines cannot stack");
        var old=c();var before=MachineItems.snapshot(old);MachineItems.initialize(old);h.assertTrue(before.equals(MachineItems.snapshot(old)),"Inventory migration renewed an existing machine");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void sequenceKeepsWorstPercentThroughDeployedMachineAndSerialization(GameTestHelper h) {
        var depotPos=new BlockPos(2,1,2);h.setBlock(depotPos,AllBlocks.DEPOT.get());h.setBlock(depotPos.above(2),AllBlocks.DEPLOYER.get());
        h.runAtTickTime(8,()->{
            var level=h.getLevel();var first=b();
            var press=SequencedAssemblyRecipe.getRecipe(level,first,AllRecipeTypes.PRESSING.getType(),PressingRecipe.class).orElseThrow().value();
            var midway=RecipeApplier.applyRecipeOn(level,first,press,false).getFirst();
            h.assertTrue(midway.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).contains(MachineItems.INHERITANCE),"Sequence discarded original machine lifetime");
            midway=ItemStack.parse(level.registryAccess(),midway.save(level.registryAccess())).orElseThrow();
            var deploying=SequencedAssemblyRecipe.getRecipe(level,midway,AllRecipeTypes.DEPLOYING.getType(),DeployerApplicationRecipe.class).orElseThrow().value();
            DepotBlockEntity depot=h.getBlockEntity(depotPos);DeployerBlockEntity deployer=h.getBlockEntity(depotPos.above(2));
            depot.setHeldItem(midway);deployer.getPlayer().setItemInHand(InteractionHand.MAIN_HAND,c());
            try {
                var field=DepotBehaviour.class.getDeclaredField("heldItem");field.setAccessible(true);
                var transported=(TransportedItemStack)field.get(depot.getBehaviour(DepotBehaviour.TYPE));
                BeltDeployerCallbacks.activate(transported,depot.getBehaviour(TransportedItemStackHandlerBehaviour.TYPE),deployer,deploying);
            } catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
            var inventory=depot.getBehaviour(DepotBehaviour.TYPE).itemHandler;ItemStack next=ItemStack.EMPTY;
            for(int i=0;i<inventory.getSlots();i++) if(inventory.getStackInSlot(i).has(com.simibubi.create.AllDataComponents.SEQUENCED_ASSEMBLY)) next=inventory.extractItem(i,1,false);
            h.assertTrue(!next.isEmpty()&&deployer.getPlayer().getMainHandItem().isEmpty(),"Deployer did not produce intermediate and consume machine ingredient");
            var finalPress=SequencedAssemblyRecipe.getRecipe(level,next,AllRecipeTypes.PRESSING.getType(),PressingRecipe.class).orElseThrow().value();
            expected(h,RecipeApplier.applyRecipeOn(level,next,finalPress,false).getFirst(),1400);h.succeed();
        });
    }
}
