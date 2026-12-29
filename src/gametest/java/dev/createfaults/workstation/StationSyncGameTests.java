package dev.createfaults.workstation;

import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class StationSyncGameTests {
    // Count requests before vanilla merges same-position updates, and decode each client snapshot.
    private static final class Probe extends MaterialStationEntity {
        final MaterialStationEntity mirror;
        int sends;
        float rpm;

        Probe(GameTestHelper h, MaterialStationBlock block) {
            super(h.absolutePos(new BlockPos(2, 2, 2)), block.defaultBlockState());
            mirror = new MaterialStationEntity(getBlockPos(), getBlockState());
            setLevel(h.getLevel());
        }

        @Override public float getSpeed() { return rpm; }

        @Override public void sendData() {
            super.sendData();
            sends++;
            var registry = getLevel().registryAccess();
            mirror.readClient(writeClient(new CompoundTag(), registry), registry);
        }

        void advance(int ticks) {
            for (int i = 0; i < ticks; i++) tick();
        }

        void checkInventory(GameTestHelper h) {
            for (int i = 0; i < inventory().getSlots(); i++)
                h.assertTrue(ItemStack.matches(inventory().getStackInSlot(i), mirror.inventory().getStackInSlot(i)),
                    "Client inventory diverged in slot " + i);
            if (blender()) {
                var registry = h.getLevel().registryAccess();
                var latest = writeClient(new CompoundTag(), registry);
                var received = mirror.writeClient(new CompoundTag(), registry);
                h.assertTrue(latest.getCompound("MaterialSlot4").equals(received.getCompound("MaterialSlot4"))
                    && latest.getInt("MaterialQueuedSlot") == received.getInt("MaterialQueuedSlot"),
                    "Client overflow diverged");
            }
        }
    }

    private static ItemStack ore(int count, int grade) {
        return MaterialPurity.set(new ItemStack(Items.RAW_IRON, count), grade);
    }

    @GameTest(template = "empty")
    public static void stationAutomationUsesPeriodicUpdatesAndFallsBack(GameTestHelper h) {
        var station = new Probe(h, Workstations.PURIFIER.get());
        var io = station.inventory();
        io.insertItem(0, ore(1, 60), false);
        h.assertTrue(station.sends == 1, "Uninitialized station missed its immediate fallback");
        station.tick();
        h.assertTrue(station.getBehaviour(FaultBehaviour.TYPE).periodicSyncActive(), "Missing periodic sync");
        station.sends = 0;
        for (int i = 0; i < 20; i++) {
            h.assertTrue(io.insertItem(0, ore(1, 60), false).isEmpty(), "Automation rejected feed");
            station.tick();
        }
        h.assertTrue(station.sends == 1, "Automation sent more than one refresh per 20 ticks");
        station.advance(20);
        h.assertTrue(station.sends == 2 && io.getStackInSlot(0).getCount() == 21, "Missing periodic refresh or input");
        station.checkInventory(h);

        h.assertTrue(station.feed(ore(1, 60)) && station.sends == 3, "Hand feed was delayed");
        station.checkInventory(h);
        h.assertTrue(station.take().getCount() == 22 && station.sends == 4, "Hand extraction was delayed");
        station.menuInventory().insertItem(0, ore(1, 60), false);
        h.assertTrue(station.sends == 5, "Menu input was delayed");
        station.setSetting(90);
        station.setRedstoneControl(true);
        h.assertTrue(station.sends == 7 && station.mirror.setting() == 90 && station.mirror.redstoneControl(),
            "Configuration update was delayed");
        station.removeBehaviour(FaultBehaviour.TYPE);
        io.insertItem(0, ore(1, 60), false);
        h.assertTrue(station.sends == 8 && io.getStackInSlot(0).getCount() == 2, "Missing behaviour lost the update");
        station.checkInventory(h);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void blenderFinishesAndRefillsOverflowOnPeriodicUpdates(GameTestHelper h) {
        var station = new Probe(h, Workstations.BLENDER.get());
        station.tick();
        station.setSetting(3);
        station.sends = 0;
        var io = station.inventory();
        io.insertItem(0, ore(3, 61), false);
        io.insertItem(1, ore(7, 80), false);
        station.rpm = 256;
        station.advance(80);
        h.assertTrue(station.sends == 4 && io.getStackInSlot(2).getCount() == 3
            && io.getStackInSlot(3).getCount() == 4, "Batch completion added a send or lost material");
        station.checkInventory(h);
        h.assertTrue(io.extractItem(3, 4, false).getCount() == 4 && station.sends == 4,
            "Automatic extraction sent an extra update");
        station.tick(); // Queued lot refills after this tick's fault update.
        station.advance(20);
        station.checkInventory(h);
        station.advance(19);
        h.assertTrue(station.sends == 6 && io.getStackInSlot(3).getCount() == 3
            && MaterialPurity.get(io.getStackInSlot(3)) == 75, "Overflow added a send or lost the last lot");
        station.checkInventory(h);
        h.succeed();
    }
}
