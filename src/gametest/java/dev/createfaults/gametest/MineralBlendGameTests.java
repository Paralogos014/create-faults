package dev.createfaults.gametest;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity;
import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.RoughMixingRecipe;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class MineralBlendGameTests {
    private static final BlockPos A = new BlockPos(2, 2, 2);
    private static final BlockPos B = new BlockPos(5, 2, 2);

    private static ItemStack iron(int count, int purity, Map<ResourceLocation, Integer> traces) {
        var stack = MaterialPurity.set(new ItemStack(Items.IRON_INGOT, count), purity, traces);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Lot A"));
        return stack;
    }

    private static void drive(GameTestHelper h, BlockPos pos, Direction face, int speed) {
        h.setBlock(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, face));
        CreativeMotorBlockEntity motor = h.getBlockEntity(pos);
        motor.generatedSpeed.setValue(speed);
    }

    private static MaterialStationEntity station(GameTestHelper h, BlockPos pos, boolean blend) {
        h.setBlock(pos, blend ? Workstations.BLENDER.get() : Workstations.PURIFIER.get());
        drive(h, pos.below(), Direction.UP, 256);
        return h.getBlockEntity(pos);
    }

    @GameTest(template = "empty", timeoutTicks = 110)
    public static void powderMillsAndCrushesWithoutInheritingOre(GameTestHelper h) {
        var center = new BlockPos(3, 3, 5);
        for (var side : List.of(Direction.WEST, Direction.EAST)) {
            var wheel = center.relative(side);
            h.setBlock(wheel, AllBlocks.CRUSHING_WHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
            drive(h, wheel.north(), Direction.SOUTH, side == Direction.WEST ? -64 : 64);
        }
        h.setBlock(A, AllBlocks.MILLSTONE.get());
        drive(h, A.below(), Direction.UP, 256);
        var dirtyAlloy = MaterialPurity.set(AllItems.ANDESITE_ALLOY.asStack(), 70, Map.of(Minerals.REDSTONE, 30));
        h.runAtTickTime(10, () -> {
            MillstoneBlockEntity mill = h.getBlockEntity(A);
            mill.inputInv.setStackInSlot(0, dirtyAlloy.copy());
        });
        h.runAtTickTime(75, () -> {
            MillstoneBlockEntity mill = h.getBlockEntity(A);
            var powder = CreateFaults.POWDER.toStack();
            h.assertTrue(!MaterialPurity.supports(powder) && mill.inputInv.getStackInSlot(0).isEmpty()
                && ItemStack.matches(mill.outputInv.getStackInSlot(0), powder), "Millstone lost stock or made impure powder");
            CrushingWheelControllerBlockEntity controller = h.getBlockEntity(center);
            controller.inventory.setStackInSlot(0, dirtyAlloy.copyWithCount(3));
            controller.inventory.remainingTime = 1;
            controller.tick();
            int count = 0;
            for (int i = 0; i < controller.inventory.getSlots(); i++) {
                var result = controller.inventory.getStackInSlot(i);
                if (result.isEmpty()) continue;
                h.assertTrue(ItemStack.isSameItemSameComponents(result, powder), "Crushing created a non-inert product");
                count += result.getCount();
            }
            h.assertTrue(count == 3, "Wrong crushing yield");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 105)
    public static void powderConsumesOnlyItsOwnShareAndResumesAfterSave(GameTestHelper h) {
        var station = station(h, A, true);
        station.setSetting(7);
        var ports = station.inventory();
        var powder = CreateFaults.POWDER.toStack();
        h.assertTrue(!ports.isItemValid(0, powder) && ports.isItemValid(1, powder), "Powder belongs only in B");
        var player = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "PowderTest"));
        var pos = h.absolutePos(A);
        player.setItemInHand(InteractionHand.MAIN_HAND, powder.copy());
        h.getBlockState(A).useItemOn(player.getMainHandItem(), h.getLevel(), player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false));
        h.assertTrue(player.getMainHandItem().isEmpty() && ItemStack.matches(ports.getStackInSlot(1), powder),
            "Manual powder input refused or duplicated");
        var feed = iron(7, 70, Map.of(Minerals.REDSTONE, 30));
        h.assertTrue(ports.insertItem(0, feed, false).isEmpty() && station.targetPurity() == 49, "Bad dilution prediction");
        h.runAtTickTime(10, () -> {
            h.assertTrue(station.progress() == 0, "Partial batch ran");
            h.assertTrue(ports.insertItem(1, powder.copyWithCount(2), false).isEmpty(), "Second slot refused powder");
        });
        h.runAtTickTime(22, () -> {
            var registry = h.getLevel().registryAccess();
            var old = station.progress();
            // Deserialize into a new entity, as happens on a chunk reload. Reloading a live kinetic
            // entity in place would bypass Create's normal kinetic network reattachment.
            var copy = new MaterialStationEntity(station.getBlockPos(), station.getBlockState());
            copy.loadWithComponents(station.saveWithFullMetadata(registry), registry);
            h.assertTrue(old > 0 && old == copy.progress() && copy.targetPurity() == 49
                && ItemStack.matches(copy.inventory().getStackInSlot(0), feed)
                && ItemStack.matches(copy.inventory().getStackInSlot(1), powder.copyWithCount(3)), "Powder lot lost on reload");
        });
        h.runAtTickTime(90, () -> {
            var result = ports.extractItem(2, 64, false);
            h.assertTrue(ItemStack.matches(result, iron(7, 49, Map.of(Minerals.REDSTONE, 21))) && station.take().isEmpty(),
                "Wrong dilution: " + result.saveOptional(h.getLevel().registryAccess()) +
                    " save=" + station.saveWithFullMetadata(h.getLevel().registryAccess()));
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 110)
    public static void inertPowderCannotBePurifiedOrEraseTheLastPoint(GameTestHelper h) {
        var purifier = station(h, A, false);
        var blend = station(h, B, true);
        var powder = CreateFaults.POWDER.toStack();
        var sample = iron(1, 1, Map.of());
        h.assertTrue(!purifier.inventory().insertItem(0, powder, false).isEmpty(), "Purifier accepted inert powder");
        var feed = iron(1, 70, Map.of(Minerals.REDSTONE, 30));
        purifier.setSetting(80);
        purifier.inventory().insertItem(0, feed, false);
        blend.inventory().insertItem(0, sample, false);
        blend.inventory().insertItem(1, powder, false);
        h.runAtTickTime(85, () -> {
            h.assertTrue(ItemStack.matches(purifier.take(), iron(1, 80, Map.of(Minerals.REDSTONE, 20)))
                && purifier.take().isEmpty(), "Refining grew a companion mineral");
            h.assertTrue(blend.targetPurity() == -1 && blend.progress() == 0
                && ItemStack.matches(blend.take(), powder) && ItemStack.matches(blend.take(), sample)
                && blend.take().isEmpty(), "Zero-primary dilution consumed material");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void dangerousSubstitutionBlockedAndSafeSplitConserved(GameTestHelper h) {
        var first = station(h, A, true);
        var split = station(h, B, true);
        var ironRed = iron(1, 70, Map.of(Minerals.REDSTONE, 30));
        first.inventory().insertItem(0, ironRed, false);
        h.assertTrue(!first.inventory().isItemValid(1, ironRed)
            && first.inventory().insertItem(1, iron(1, 70, Map.of(Minerals.COPPER, 30)), false).isEmpty(),
            "Equal grade input must have a different composition");
        split.setSetting(3);
        split.inventory().insertItem(0, iron(3, 61, Map.of(Minerals.REDSTONE, 20, Minerals.COPPER, 19)), false);
        split.inventory().insertItem(1, iron(7, 80, Map.of(Minerals.REDSTONE, 10, Minerals.COPPER, 10)), false);
        h.runAtTickTime(92, () -> {
            h.assertTrue(first.inventory().getStackInSlot(2).isEmpty() && first.inventory().getStackInSlot(3).isEmpty()
                && ItemStack.matches(first.take(), iron(1, 70, Map.of(Minerals.COPPER, 30)))
                && ItemStack.matches(first.take(), ironRed) && first.take().isEmpty(),
                "Both items could become substitutes for both minerals");
            var lookup = h.getLevel().registryAccess();
            split.loadWithComponents(split.saveWithFullMetadata(lookup), lookup);
            int primary = 0, red = 0, copper = 0, count = 0;
            for (int i = 0; i < 3; i++) {
                var output = split.take();
                var traces = MaterialPurity.impurities(output);
                int size = output.getCount();
                count += size;
                primary += size * MaterialPurity.get(output);
                red += size * traces.getOrDefault(Minerals.REDSTONE, 0);
                copper += size * traces.getOrDefault(Minerals.COPPER, 0);
            }
            h.assertTrue(count == 10 && primary == 743 && red == 130 && copper == 127
                && split.take().isEmpty(), "Split batch grew/lost minerals " + primary + "/" + red + "/" + copper);
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 155)
    public static void roughMixerAcceptsPowderInEitherOrderAndPreservesTraceTotals(GameTestHelper h) {
        for (var pos : List.of(A, B)) {
            h.setBlock(pos, AllBlocks.BASIN.get());
            h.setBlock(pos.above(2), AllBlocks.MECHANICAL_MIXER.get());
            var gear = pos.above(2).south();
            h.setBlock(gear, AllBlocks.COGWHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
            drive(h, gear.above(), Direction.DOWN, 128);
        }
        h.runAtTickTime(10, () -> {
            for (var pos : List.of(A, B)) {
                var fault = FaultGameTests.behaviour(h, pos.above(2));
                var tag = fault.snapshot();
                tag.putInt("version", 2);
                tag.putInt("precision", 50);
                fault.restoreSnapshot(tag);
            }
            BasinBlockEntity powder = h.getBlockEntity(A);
            BasinBlockEntity mixed = h.getBlockEntity(B);
            var feed = iron(1, 70, Map.of(Minerals.REDSTONE, 30));
            var dust = CreateFaults.POWDER.toStack();
            MechanicalMixerBlockEntity mixer = h.getBlockEntity(A.above(2));
            for (var order : List.of(List.of(feed, dust), List.of(dust, feed))) {
                var in = powder.getInputInventory();
                in.setStackInSlot(0, order.getFirst().copy());
                in.setStackInSlot(1, order.getLast().copy());
                var candidate = RoughMixingRecipe.candidate(mixer);
                h.assertTrue(candidate != null && BasinRecipe.match(powder, candidate), "Powder recipe missing");
                in.setStackInSlot(1, ItemStack.EMPTY);
                h.assertTrue(!BasinRecipe.apply(powder, candidate) && ItemStack.matches(in.getStackInSlot(0), order.getFirst()),
                    "Consumed modified powder batch");
                in.setStackInSlot(1, order.getLast().copy());
            }
            powder.notifyChangeOfContents();
            ItemHandlerHelper.insertItemStacked(mixed.getInputInventory(), iron(1, 60, Map.of(Minerals.REDSTONE, 30, Minerals.COPPER, 10)), false);
            ItemHandlerHelper.insertItemStacked(mixed.getInputInventory(), iron(1, 80, Map.of(Minerals.COPPER, 10, Minerals.REDSTONE, 10)), false);
            mixed.notifyChangeOfContents();
        });
        h.runAtTickTime(135, () -> {
            BasinBlockEntity powder = h.getBlockEntity(A);
            BasinBlockEntity mixed = h.getBlockEntity(B);
            var diluted = powder.getOutputInventory();
            h.assertTrue(powder.getInputInventory().isEmpty()
                && ItemStack.matches(diluted.extractItem(0, 64, false), iron(1, 49, Map.of(Minerals.REDSTONE, 21)))
                && diluted.isEmpty(), "Rough dilution lost components or created extra stock");
            var output = mixed.getOutputInventory();
            var a = output.extractItem(0, 64, false);
            var b = output.extractItem(1, 64, false);
            var x = MaterialPurity.impurities(a);
            var y = MaterialPurity.impurities(b);
            h.assertTrue(mixed.getInputInventory().isEmpty() && output.isEmpty()
                && MaterialPurity.get(a) == 66 && MaterialPurity.get(b) == 74
                && x.get(Minerals.REDSTONE) + y.get(Minerals.REDSTONE) == 40
                && x.get(Minerals.COPPER) + y.get(Minerals.COPPER) == 20,
                "Rough mix must conserve both active traces");
            h.succeed();
        });
    }
}
