package dev.createfaults.gametest;

import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;

import static dev.createfaults.gametest.SableLifecycleGameTests.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class SablePurityGameTests {
    @GameTest(template="empty", timeoutTicks=65, batch="sable_multiblock")
    public static void depotSurvivesSableTransferExactlyOnce(GameTestHelper h) {
        var rel = new BlockPos(3, 2, 3);
        var level = h.getLevel();
        var origin = h.absolutePos(rel);
        var bag = dev.createfaults.bag.Bags.PRODUCT.toStack();
        var steel = MaterialPurity.set(new ItemStack(Items.IRON_INGOT, 19), 90,
            java.util.Map.of(dev.createfaults.api.Minerals.COAL,10));
        dev.createfaults.bag.Bags.insert(bag,steel,false);
        dev.createfaults.bag.Bags.setLocked(bag,0,true);
        var original = bag.copy();
        h.setBlock(rel,dev.createfaults.logistics.SortingDepot.BLOCK.get());
        dev.createfaults.logistics.DepotEntity depot = h.getBlockEntity(rel);
        h.assertTrue(depot.install(bag),"Sable test bag not installed");
        var assembly=assemble(h,origin,List.of(origin));
        h.runAfterDelay(4,()->{
            try {
                var plot=assembly.plotPos();
                h.assertTrue(level.getBlockEntity(plot) instanceof dev.createfaults.logistics.DepotEntity moved
                    && moved.fillSignal()>0 && moved.ports().extractItem(1,64,false).isEmpty(), "Sable lost lock or bag");
                call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel", void.class,
                    new Class<?>[]{Level.class, type("sublevel.SubLevel"), BlockPos.class, BlockPos.class, Rotation.class, boolean.class},
                    level, assembly.subLevel(), plot, origin, Rotation.CLOCKWISE_90, false);
                dev.createfaults.logistics.DepotEntity restored=h.getBlockEntity(rel);
                h.assertTrue(ItemStack.matches(restored.uninstall(),original) && restored.uninstall().isEmpty(),
                    "Sable failed to restore one intact product bag");
                for (var p : List.of(origin,plot))
                    h.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                        new net.minecraft.world.phys.AABB(p).inflate(2), e -> dev.createfaults.bag.Bags.isBag(e.getItem())).isEmpty(),
                        "Sable dropped an extra bag");
                h.succeed();
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 60, batch = "sable_multiblock")
    public static void sableMovesAssayedMaterialsAndWritesPlotAttachments(GameTestHelper h) {
        var relative = new BlockPos(3, 2, 3);
        var origin = h.absolutePos(relative);
        PurityGameTests.place(h, relative, MaterialPurity.set(new ItemStack(Items.OAK_LOG), 94));
        PurityGameTests.place(h, relative.east(), MaterialPurity.set(new ItemStack(Items.OAK_LOG), 25));
        PurityGameTests.place(h, relative.west(), PurityGameTests.mixedAlloy(3, 88));
        var level = h.getLevel();
        var assembly = assemble(h, origin, List.of(origin, origin.east(), origin.west()));
        h.runAfterDelay(5, () -> {
            try {
                var at = assembly.plotPos();
                h.assertTrue(MaterialPurity.get(Block.getDrops(level.getBlockState(at), level, at, null).getFirst()) == 94
                    && MaterialPurity.get(Block.getDrops(level.getBlockState(at.east()), level, at.east(), null).getFirst()) == 25,
                    "Sable assembly changed individual log grades");
                Object plot = call(assembly.subLevel(), type("sublevel.SubLevel"), "getPlot", type("sublevel.plot.LevelPlot"), new Class<?>[0]);
                var serialized = (CompoundTag) call(plot, type("sublevel.plot.ServerLevelPlot"), "save", CompoundTag.class, new Class<?>[0]);
                var chunks = serialized.getCompound("chunks");
                h.assertTrue(!serialized.getCompound("neoforge:attachments").contains("create_faults:placed_materials")
                    && chunks.getAllKeys().stream().anyMatch(key -> chunks.getCompound(key).getCompound("neoforge:attachments")
                        .getCompound("create_faults:placed_materials").size() == 3),
                    "Sable plot did not serialize all material grades inside their own chunk");
                call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel", void.class,
                    new Class<?>[]{Level.class, type("sublevel.SubLevel"), BlockPos.class, BlockPos.class, Rotation.class, boolean.class},
                    level, assembly.subLevel(), at, origin, Rotation.CLOCKWISE_90, false);
                h.assertTrue(MaterialPurity.get(PurityGameTests.drop(h, relative)) == 94
                    && MaterialPurity.get(PurityGameTests.drop(h, relative.south())) == 25,
                    "Sable rotated disassembly swapped or renewed material grades");
                var alloy = PurityGameTests.drop(h, relative.north());
                h.assertTrue(Precision.of(alloy) == 3 && MaterialPurity.get(alloy) == 88, "Sable changed alloy quality");
                h.assertTrue(MaterialPurity.impurities(alloy).equals(MaterialPurity.impurities(PurityGameTests.mixedAlloy(3, 88))),
                    "Sable lost multiple alloy companions");
                h.succeed();
            } catch (ClassNotFoundException exception) { throw new AssertionError(exception); }
        });
    }
}
