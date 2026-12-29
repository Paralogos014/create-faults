package dev.createfaults.persistencetest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.OreVeins;
import dev.createfaults.precision.StockEffects;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** No saved fixture is applied on restart. The manifest is compared to the world before its first tick. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class MineralRestart {
    private static final String PHASE = System.getProperty("faults.persistencePhase", "");
    private static final Path FILE = Path.of("mineral-reference.nbt");
    private static final BlockPos MIX = new BlockPos(8, 300, 8);
    private static final BlockPos CLUTCH = MIX.east(3);
    private static final BlockPos DEPOT = MIX.west(3);
    private static dev.createfaults.logistics.DepotEntity depot() {
        return (dev.createfaults.logistics.DepotEntity)level.getBlockEntity(DEPOT);
    }
    private static net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity furnace() {
        return (net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity)level.getBlockEntity(DEPOT.above());
    }
    private static ServerLevel level;
    private static int ticks;
    private static float previous;
    private static boolean done;
    private static CompoundTag terrain;

    private static ItemStack metal(int primary, int secondary) {
        return MaterialPurity.set(new ItemStack(Items.IRON_INGOT, 7), primary, Map.of(Minerals.REDSTONE, secondary));
    }

    private static CompoundTag sampleTerrain() {
        long start = System.nanoTime();
        var samples = new CompoundTag();
        var types = new HashSet<String>();
        var assays = new HashSet<Minerals.Assay>();
        int used = 0, entries = 0, zinc = 0, example = 0;
        var pick = new ItemStack(Items.DIAMOND_PICKAXE);
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
            var chunk = level.getChunk(x, z);
            var data = chunk.writeAttachmentsToNBT(level.registryAccess());
            String key = "create_faults:vein_samples";
            check(data != null && data.contains(key, Tag.TAG_INT_ARRAY), "Missing samples at " + chunk.getPos());
            int[] packed = data.getIntArray(key);
            samples.putIntArray(x + "_" + z, packed);
            entries += packed.length;
            for (var entry : packed) {
                var pos = new BlockPos(16*x + (entry >> 12 & 15), entry >> 20, 16*z + (entry >> 16 & 15));
                var state = chunk.getBlockState(pos);
                if (!Minerals.isOre(state)) continue;
                int sample = OreVeins.sampleAt(chunk, pos);
                check(sample == (entry & 4095), "Packed sample mismatch at " + pos);
                var type = Minerals.family(state.getBlock().asItem());
                var batch = Minerals.assay(type, sample);
                types.add(type.toString());
                assays.add(batch);
                used++;
                if (type.equals(Minerals.ZINC)) zinc++;
                if (type.equals(Minerals.IRON) && batch.impurities().getOrDefault(Minerals.REDSTONE, 0) == 30
                    && batch.purity() == 70) {
                    var drops = Block.getDrops(state, level, pos, null, null, pick);
                    check(!drops.isEmpty() && drops.getFirst().is(Items.RAW_IRON) && MaterialPurity.get(drops.getFirst()) == 70
                        && MaterialPurity.impurities(drops.getFirst()).equals(batch.impurities()), "Wrong natural 70/30 lot");
                    example++;
                }
            }
        }
        check(used > 100 && types.size() > 4 && zinc > 0 && example > 0, "Not enough natural samples, zinc=" + zinc + " example=" + example);
        CreateFaults.LOGGER.info("FAULTS_ORE_TERRAIN phase={} chunks=16 entries={} active={} rawBytes={} minerals={} assays={} zinc={} iron7030={} elapsedMs={}",
            PHASE, entries, used, 4L * entries, types.size(), assays.size(), zinc, example, (System.nanoTime()-start)/1_000_000);
        return samples;
    }

    private static MaterialStationEntity station() { return (MaterialStationEntity) level.getBlockEntity(MIX); }
    private static CompoundTag capture() {
        var result = new CompoundTag();
        result.put("terrain", terrain);
        result.put("depot", depot().saveWithFullMetadata(level.registryAccess()));
        result.put("furnace", furnace().saveWithFullMetadata(level.registryAccess()));
        var data = station().saveWithFullMetadata(level.registryAccess());
        var panel = new CompoundTag();
        for (String key : data.getAllKeys()) if (key.startsWith("Material")) panel.put(key, data.get(key).copy());
        result.put("panel", panel);
        result.put("wear", data.getCompound(FaultBehaviour.KEY));
        result.put("clutch", level.getBlockEntity(CLUTCH).saveWithFullMetadata(level.registryAccess()).getCompound(FaultBehaviour.KEY));
        result.putLong("clock", level.getGameTime());
        return result;
    }

    @SubscribeEvent public static void start(ServerStartedEvent event) {
        if (!PHASE.equals("mineral_seed") && !PHASE.equals("mineral_resume")) return;
        level = event.getServer().overworld();
        try {
            terrain = sampleTerrain();
            if (PHASE.equals("mineral_seed")) {
                check(!Files.exists(FILE), "Not a fresh world");
                level.setChunkForced(0, 0, true);
                level.setBlockAndUpdate(DEPOT, dev.createfaults.logistics.SortingDepot.BLOCK.get().defaultBlockState());
                level.setBlockAndUpdate(DEPOT.above(), net.minecraft.world.level.block.Blocks.BLAST_FURNACE.defaultBlockState());
                var bag = dev.createfaults.bag.Bags.PRODUCT.toStack();
                dev.createfaults.bag.Bags.insert(bag, metal(70,30), false);
                dev.createfaults.bag.Bags.setLocked(bag, 0, true);
                check(depot().install(bag), "Could not install bag");
                depot().sample(metal(70,30));
                depot().cycle();
                furnace().setItem(0, MaterialPurity.set(new ItemStack(Items.RAW_IRON), 80, Map.of(Minerals.COAL,20)));
                furnace().setItem(1, MaterialPurity.set(new ItemStack(Items.COAL), 70, Map.of(Minerals.REDSTONE,30)));
                level.setBlockAndUpdate(MIX, Workstations.BLENDER.get().defaultBlockState());
                station().setSetting(7);
                check(station().inventory().insertItem(0, metal(70, 30), false).isEmpty()
                    && station().inventory().insertItem(1, CreateFaults.POWDER.get().getDefaultInstance().copyWithCount(3), false).isEmpty(), "Feed failed");
                level.setBlockAndUpdate(MIX.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
                    .setValue(BlockStateProperties.FACING, Direction.UP));
                ((CreativeMotorBlockEntity)level.getBlockEntity(MIX.below())).generatedSpeed.setValue(128);
                var grid = CraftingInput.of(3,1,List.of(AllBlocks.SHAFT.asStack(), metal(70,30).copyWithCount(1), AllBlocks.ANDESITE_CASING.asStack()));
                var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow();
                var clutch = recipe.value().assemble(grid, level.registryAccess());
                check(clutch.is(AllBlocks.CLUTCH.asItem()) && StockEffects.read(MachineItems.snapshot(clutch)).fraction() == 30,
                    "Missing substitute before placement");
                level.setBlockAndUpdate(CLUTCH, AllBlocks.CLUTCH.getDefaultState());
                PersistenceAcceptance.fault(level, CLUTCH).restoreSnapshot(MachineItems.snapshot(clutch));
            } else {
                var saved = NbtIo.readCompressed(FILE, NbtAccounter.unlimitedHeap());
                check(saved.getLong("pid") != ProcessHandle.current().pid(), "Expected another JVM");
                saved.remove("pid");
                var observed = capture();
                NbtIo.writeCompressed(observed, Path.of("mineral-observed.nbt"));
                for (var key : saved.getAllKeys()) check(saved.get(key).equals(observed.get(key)), "Restart changed " + key);
                previous = station().progress();
                check(previous > 0 && station().targetPurity() == 49, "Restart lost powder progress");
                CreateFaults.LOGGER.info("FAULTS_ORE_RESTART_EXACT progress={} purity=49 substitute=30", previous);
            }
        } catch (Throwable failure) { fail(failure); }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (level == null || done) return;
        try {
            ++ticks;
            if (PHASE.equals("mineral_seed")) {
                if (ticks < 30) return;
                check(station().progress() > 0 && station().progressPercent() < 100, "No active powder batch");
                var reference = capture();
                var fire = reference.getCompound("furnace");
                check(fire.getInt("CookTime") > 0 && fire.getInt("CookTimeTotal") == 90
                    && fire.getCompound("CreateFaultsFire").getString("Kind").equals("REDSTONE")
                    && fire.getCompound("CreateFaultsFire").getInt("Spent") > 0, "Inactive fire at restart");
                reference.putLong("pid", ProcessHandle.current().pid());
                NbtIo.writeCompressed(reference, FILE);
            } else {
                check(ticks < 180, "Restored motor stalled");
                if (station().inventory().getStackInSlot(2).isEmpty()) {
                    check(station().progress() >= previous, "Reset mid-batch");
                    previous = station().progress();
                    return;
                }
                if (depot().ports().getStackInSlot(1).isEmpty()) return;
                var steel = depot().ports().extractItem(1, 64, false);
                var bag = depot().uninstall();
                var lots = dev.createfaults.bag.Bags.lots(bag);
                check(steel.getCount() == 1 && dev.createfaults.precision.Metallurgy.grade(steel) == dev.createfaults.precision.Metallurgy.Grade.MEDIUM
                    && lots.size()==1 && lots.getFirst().locked() && lots.getFirst().count()==7
                    && ItemStack.matches(lots.getFirst().stack(), metal(70,30).copyWithCount(1))
                    && furnace().isEmpty(), "Restart failed to resume the exact furnace and bag lots");
                CreateFaults.LOGGER.info("FAULTS_STEEL_RESTART_EXACT locked=7 steel=1 iron={} coal={} ticks={}",
                    MaterialPurity.get(steel),MaterialPurity.share(steel, Minerals.COAL),ticks);
                check(ItemStack.matches(station().take(), metal(49, 21)) && station().take().isEmpty(), "Wrong dilution after restart");
                CreateFaults.LOGGER.info("FAULTS_ORE_RESUMED count=7 iron=49 redstone=21 inert=30 ticks={}", ticks);
            }
            CreateFaults.LOGGER.info("FAULTS_MINERALS_PASSED phase={}", PHASE);
            done = true;
            event.getServer().halt(false);
        } catch (Throwable failure) { fail(failure); }
    }

    private static void fail(Throwable error) {
        done = true;
        CreateFaults.LOGGER.error("FAULTS_MINERALS_FAILED phase={}", PHASE, error);
        level.getServer().halt(false);
    }
}
