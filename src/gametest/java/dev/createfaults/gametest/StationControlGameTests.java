package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.createfaults.gametest.FaultGameTests.MACHINE;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class StationControlGameTests {
    private static MaterialStationEntity install(GameTestHelper h, boolean blend) {
        h.setBlock(MACHINE, blend ? Workstations.BLENDER.get() : Workstations.PURIFIER.get());
        h.setBlock(MACHINE.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(BlockStateProperties.FACING, Direction.UP));
        CreativeMotorBlockEntity motor = h.getBlockEntity(MACHINE.below());
        motor.generatedSpeed.setValue(128);
        return h.getBlockEntity(MACHINE);
    }

    private static ItemStack lot(String label, int count, int grade) {
        var item = MaterialPurity.set(new ItemStack(Items.RAW_COPPER, count), grade);
        item.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        return item;
    }

    private static MaterialStationEntity restore(GameTestHelper h, MaterialStationEntity station, CompoundTag data) {
        var copy = new MaterialStationEntity(station.getBlockPos(), station.getBlockState());
        copy.loadWithComponents(data, h.getLevel().registryAccess());
        return copy;
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void weightedBatchRetainsNamesAndReleasesRemainderAfterReload(GameTestHelper h) {
        var station = install(h, true);
        station.setSetting(3);
        var io = station.inventory();
        io.insertItem(0, lot("A", 3, 61), false);
        io.insertItem(1, lot("B", 6, 80), false);
        h.runAtTickTime(8, () -> {
            h.assertTrue(station.getSpeed() != 0 && station.progress() == 0 && station.targetPurity() == 74,
                "3:7 preview required a full batch or work began with only six items on the right");
            io.insertItem(1, lot("B", 1, 80), false);
        });
        h.runAtTickTime(119, () -> {
            // 3*61 + 7*80 = 743. A retains three 74s; B retains four 74s and three 75s.
            h.assertTrue(io.getStackInSlot(0).isEmpty() && io.getStackInSlot(1).isEmpty()
                && ItemStack.matches(io.getStackInSlot(2), lot("A", 3, 74))
                && ItemStack.matches(io.getStackInSlot(3), lot("B", 4, 74)), "Incorrect 3:7 products");
            var registry = h.getLevel().registryAccess();
            var saved = station.saveWithFullMetadata(registry);
            var copy = restore(h, station, saved);
            h.assertTrue(copy.setting() == 3 && ItemStack.matches(copy.take(), lot("B", 4, 74))
                && ItemStack.matches(copy.take(), lot("A", 3, 74)) && ItemStack.matches(copy.take(), lot("B", 3, 75))
                && copy.take().isEmpty(), "Save lost or duplicated the split grade");
            station.loadWithComponents(saved, registry);
            h.assertTrue(ItemStack.matches(io.extractItem(3, 64, false), lot("B", 4, 74)),
                "Output extraction lost the low portion");
            station.menuInventory().setStackInSlot(3, ItemStack.EMPTY);
        });
        h.runAtTickTime(122, () -> {
            h.assertTrue(ItemStack.matches(io.extractItem(3, 64, false), lot("B", 3, 75))
                && ItemStack.matches(station.take(), lot("A", 3, 74)) && station.take().isEmpty(),
                "Output refill did not restore the queued high portion exactly once");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 80)
    public static void changingRatioOrMenuInputInvalidatesWorkButNeverConsumesStock(GameTestHelper h) {
        var station = install(h, true);
        var menu = station.menuInventory();
        menu.setStackInSlot(0, lot("A", 1, 61));
        menu.setStackInSlot(1, lot("B", 1, 80));
        menu.setStackInSlot(2, lot("Forged", 64, 100));
        h.assertTrue(menu.getStackInSlot(2).isEmpty() && !menu.insertItem(3, lot("B", 1, 80), false).isEmpty()
            && station.inventory().extractItem(0, 1, false).isEmpty(), "Output accepted insertion or input leaked");
        h.runAtTickTime(9, () -> {
            h.assertTrue(station.progressPercent() > 0, "Mixer did not start");
            float before = station.progress();
            station.setSetting(5);
            station.setRedstoneControl(true);
            menu.extractItem(0, 1, true);
            station.menuSlotChanged(0);
            h.assertTrue(station.progress() == before, "No-op edit or simulated pickup reset work");
            station.setSetting(3);
            h.assertTrue(station.progress() == 0 && station.targetPurity() == 74, "Old progress survived ratio change");
        });
        h.runAtTickTime(15, () -> {
            h.assertTrue(station.progress() == 0 && ItemStack.matches(menu.getStackInSlot(0), lot("A", 1, 61))
                && ItemStack.matches(menu.getStackInSlot(1), lot("B", 1, 80)), "New 3:7 setting consumed a partial lot");
            station.setSetting(5);
        });
        h.runAtTickTime(22, () -> {
            h.assertTrue(station.progress() > 0 && ItemStack.matches(menu.extractItem(0, 1, false), lot("A", 1, 61))
                && station.progress() == 0 && ItemStack.matches(station.take(), lot("B", 1, 80)),
                "Manual withdrawal carried progress to the next lot or lost an ingredient");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 115)
    public static void dismantlingReleasesBothGradesFromASplitLeftOutput(GameTestHelper h) {
        var station = install(h, true);
        station.setSetting(7);
        station.inventory().insertItem(0, lot("A", 7, 61), false);
        station.inventory().insertItem(1, lot("B", 3, 80), false);
        h.runAtTickTime(104, () -> {
            // 7*61 + 3*80 = 667. The left lot must split between grades 66 and 67.
            h.assertTrue(ItemStack.matches(station.inventory().getStackInSlot(2), lot("A", 3, 66)),
                "Wrong left split before dismantling");
            h.getLevel().destroyBlock(station.getBlockPos(), false);
            var drops = h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(station.getBlockPos()).inflate(2), e -> e.getItem().is(Items.RAW_COPPER));
            h.assertTrue(drops.size() == 3
                && drops.stream().anyMatch(e -> ItemStack.matches(e.getItem(), lot("A", 3, 66)))
                && drops.stream().anyMatch(e -> ItemStack.matches(e.getItem(), lot("A", 4, 67)))
                && drops.stream().anyMatch(e -> ItemStack.matches(e.getItem(), lot("B", 3, 67))),
                "Dismantling lost or duplicated a split lot");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 110)
    public static void refiningStopsAtThePanelTargetAndStillRequiresMultiplePasses(GameTestHelper h) {
        var station = install(h, false);
        var io = station.inventory();
        station.setSetting(67);
        h.assertTrue(station.targetPurity() == -1 && !io.insertItem(0, lot("A", 1, 67), false).isEmpty(),
            "Purifier accepted material already at target");
        io.insertItem(0, lot("A", 1, 45), false);
        h.runAtTickTime(10, () -> h.assertTrue(station.targetPurity() == 65, "Preview ignored the step cap"));
        h.runAtTickTime(40, () -> {
            var first = io.extractItem(1, 1, false);
            h.assertTrue(ItemStack.matches(first, lot("A", 1, 65)), "A single pass bypassed the step cap");
            h.assertTrue(io.insertItem(0, first, false).isEmpty() && station.targetPurity() == 67,
                "Second pass did not preview the truncated target");
        });
        h.runAtTickTime(80, () -> {
            var last = station.take();
            h.assertTrue(ItemStack.matches(last, lot("A", 1, 67)) && !io.insertItem(0, last, false).isEmpty()
                && station.take().isEmpty(), "Final pass overshot target or reaccepted finished ore");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 65)
    public static void redstoneOverridesOnlyWhilePoweredAndSavedProgressTracksActiveRatio(GameTestHelper h) {
        var station = install(h, true);
        station.setSetting(3);
        station.inventory().insertItem(0, lot("A", 9, 61), false);
        station.inventory().insertItem(1, lot("B", 7, 80), false);
        h.setBlock(MACHINE.east(), Blocks.REDSTONE_BLOCK);
        h.runAtTickTime(8, () -> {
            h.assertTrue(!station.redstoneControl() && station.signal() == 15 && station.effectiveSetting() == 3
                && station.progress() > 0, "Power overrode manual mode");
            station.setRedstoneControl(true);
            h.assertTrue(station.effectiveSetting() == 9 && station.progress() == 0, "Powered 9:1 override failed");
        });
        h.runAtTickTime(20, () -> {
            var registry = h.getLevel().registryAccess();
            var saved = station.saveWithFullMetadata(registry);
            var copy = restore(h, station, saved);
            h.assertTrue(copy.saveWithFullMetadata(registry).getInt("MaterialQueuedSlot")==saved.getInt("MaterialQueuedSlot"),
                "Empty split output changed its destination on reload");
            h.assertTrue(copy.redstoneControl() && copy.setting() == 3 && copy.effectiveSetting() == 9
                && copy.progress() > 0 && copy.progressPercent() == station.progressPercent(),
                "Save lost manual setting, powered recipe or partial work");
            var mirror = new MaterialStationEntity(station.getBlockPos(), station.getBlockState());
            mirror.readClient(station.writeClient(new CompoundTag(), registry), registry);
            h.assertTrue(mirror.setting() == 3 && mirror.redstoneControl() && mirror.effectiveSetting() == 9
                && mirror.progressPercent() == station.progressPercent(), "Client packet lost the control state");
            h.setBlock(MACHINE.east(), Blocks.AIR);
        });
        h.runAtTickTime(23, () -> {
            h.assertTrue(station.signal() == 0 && station.effectiveSetting() == 3 && station.progressPercent() < 7
                && station.inventory().getStackInSlot(0).getCount() == 9
                && station.inventory().getStackInSlot(1).getCount() == 7,
                "Falling edge failed to restore manual setting or retained excess work");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void oldStationTagsKeepWorkAndUseOriginalDefaults(GameTestHelper h) {
        for (boolean blend : new boolean[]{true, false}) {
            h.setBlock(MACHINE, blend ? Workstations.BLENDER.get() : Workstations.PURIFIER.get());
            MaterialStationEntity station = h.getBlockEntity(MACHINE);
            station.inventory().insertItem(0, lot("A", 1, 40), false);
            if (blend) station.inventory().insertItem(1, lot("B", 1, 80), false);
            var legacy = station.saveWithFullMetadata(h.getLevel().registryAccess());
            for (String key : new String[]{"MaterialSetting", "MaterialActiveSetting", "MaterialRedstone",
                "MaterialQueuedSlot", "MaterialSlot4"}) legacy.remove(key);
            legacy.putFloat("MaterialProgress", blend ? 1280 : 1920);
            var copy = restore(h, station, legacy);
            h.assertTrue(copy.setting() == (blend ? 5 : 100) && !copy.redstoneControl() && copy.progressPercent() == 50
                && ItemStack.matches(copy.inventory().getStackInSlot(0), lot("A", 1, 40)),
                "Old station tag lost its original recipe or progress");
        }
        h.succeed();
    }
}
