package dev.createfaults.gametest;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.HarvestPurity;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.OreVeins;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Map;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class OreVeinGameTests {
    @GameTest(template = "empty", timeoutTicks = 50, batch = "ore_generation")
    public static void oreFeaturesWriteOneSampleAndPromoteAttachments(GameTestHelper h) {
        // Center the clay bed exactly on a chunk boundary, in empty sky above the isolated test batch.
        var middle = h.absolutePos(new BlockPos(4, 4, 4));
        var origin = new BlockPos((middle.getX() + 8) & ~15, middle.getY() + 32, (middle.getZ() & ~15) + 8);
        var bed = BlockPos.betweenClosed(origin.offset(-3, -3, -3), origin.offset(3, 3, 3));
        for (var at : bed) h.assertTrue(h.getLevel().isEmptyBlock(at), "Expected an empty sky fixture");
        try {
            generate(h, origin, Feature.ORE, Blocks.IRON_ORE, Minerals.IRON);
            generate(h, origin, Feature.ORE, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:zinc_ore")), Minerals.ZINC);
            generate(h, origin, Feature.SCATTERED_ORE, Blocks.ANCIENT_DEBRIS, Minerals.NETHERITE);
        } finally {
            for (var at : bed) h.getLevel().setBlock(at, Blocks.AIR.defaultBlockState(), 2);
        }
        h.succeed();
    }

    private static void generate(GameTestHelper h, BlockPos origin, Feature<OreConfiguration> feature, Block block, ResourceLocation mineral) {
        var level = h.getLevel();
        var min = origin.offset(-3, -3, -3);
        var max = origin.offset(3, 3, 3);
        var config = new OreConfiguration(new BlockMatchTest(Blocks.CLAY), block.defaultBlockState(), 18);
        var positions = new ArrayList<BlockPos>();
        int chunks = 0;
        for (int seed = 0; seed < 20 && chunks < 2; seed++) {
            positions.clear();
            for (var at : BlockPos.betweenClosed(min, max)) level.setBlock(at, Blocks.CLAY.defaultBlockState(), 2);
            // Unlike WorldGenRegion, a completed GameTest chunk has discarded the worldgen heightmap.
            if (feature == Feature.ORE) {
                for (int dx : new int[]{-5, 5})
                    Heightmap.primeHeightmaps(level.getChunkAt(origin.offset(dx, 0, 0)),
                        java.util.EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG));
            }
            feature.place(config, level, level.getChunkSource().getGenerator(), RandomSource.create(seed), origin);
            for (var at : BlockPos.betweenClosed(min, max)) if (level.getBlockState(at).is(block)) positions.add(at.immutable());
            chunks = (int) positions.stream().mapToInt(at -> at.getX() >> 4).distinct().count();
        }
        h.assertTrue(chunks == 2, "Expected a cross-chunk vein of " + block);
        var first = positions.getFirst();
        var chunk = level.getChunkAt(first);
        int sample = OreVeins.sampleAt(chunk, first);
        h.assertTrue(sample >= 0, "Generated ore used the legacy fallback");
        var assay = Minerals.assay(mineral, sample);
        for (var at : positions) {
            h.assertTrue(OreVeins.sampleAt(level.getChunkAt(at), at) == sample, "Different samples within a single vein");
            var stack = PurityGameTests.dropAt(h, at);
            h.assertTrue(MaterialPurity.get(stack) == assay.purity() && MaterialPurity.impurities(stack).equals(assay.impurities()),
                "Vein composition not on actual drops");
        }
        var access = level.registryAccess();
        var proto = new ProtoChunk(chunk.getPos(), UpgradeData.EMPTY, level, access.registryOrThrow(Registries.BIOME), null);
        var attachments = new CompoundTag();
        attachments.putIntArray("create_faults:vein_samples", chunk.writeAttachmentsToNBT(access).getIntArray("create_faults:vein_samples"));
        proto.readAttachmentsFromNBT(access, attachments);
        var promoted = new LevelChunk(level, proto, null);
        h.assertTrue(OreVeins.sampleAt(proto, first) == sample && OreVeins.sampleAt(promoted, first) == sample
            && promoted.writeAttachmentsToNBT(access).get("create_faults:vein_samples").equals(attachments.get("create_faults:vein_samples")),
            "Chunk promotion discarded or altered mineral samples");
        var state = level.getBlockState(first);
        level.setBlock(first, Blocks.AIR.defaultBlockState(), 2);
        h.assertTrue(OreVeins.sampleAt(chunk, first) == -1, "Mined ore retained a stale sample");
        var loot = Block.getDrops(state, level, first, null, null, new ItemStack(Items.DIAMOND_PICKAXE)).getFirst();
        h.assertTrue(MaterialPurity.get(loot) == assay.purity() && MaterialPurity.impurities(loot).equals(assay.impurities()),
            "Loot query after mining lost the generation sample");
        CreateFaults.LOGGER.info("FAULTS_VEIN_EXACT ore={} pieces={} sample={} grade={} impurities={} chunks={}",
            mineral, positions.size(), sample, assay.purity(), assay.impurities(), chunks);
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    public static void oldOreAndCreateStoneUseStableFallback(GameTestHelper h) {
        var pos = new BlockPos(3, 2, 3);
        var level = h.getLevel();
        var at = h.absolutePos(pos);
        for (String name : new String[]{"minecraft:deepslate_iron_ore", "create:crimsite", "create:ochrum", "create:veridium", "create:asurine"}) {
            var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(name));
            h.setBlock(pos, block);
            var first = PurityGameTests.drop(h, pos);
            var second = PurityGameTests.drop(h, pos);
            h.assertTrue(MaterialPurity.has(first) && !MaterialPurity.impurities(first).isEmpty()
                && ItemStack.isSameItemSameComponents(first, second)
                && OreVeins.sampleAt(level.getChunkAt(at), at) == -1, "Geological fallback changed or wrote natural data for " + name);
        }
        var old = new CompoundTag();
        old.putByte("a", (byte) 37);
        old.putShort("b", (short) ((43 << 8) | 95));
        h.assertTrue(HarvestPurity.readMark(old, "a").equals(new HarvestPurity.Mark(37, -1, Map.of()))
            && HarvestPurity.readMark(old, "b").equals(new HarvestPurity.Mark(95, 42, Map.of())), "Lost legacy deposits");
        HarvestPurity.writeMark(old, "c", new HarvestPurity.Mark(70, -1, Map.of(Minerals.REDSTONE, 30)));
        old.getCompound("c").getCompound("traces").putByte("minecraft:iron", (byte) 1);
        h.assertTrue(HarvestPurity.readMark(old, "c").traces().isEmpty(), "Invalid share budget accepted");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void pistonPreservesAssayedOreAndExternalMineralId(GameTestHelper h) {
        var pos = new BlockPos(3, 2, 2);
        var traces = Map.of(Minerals.REDSTONE, 25, ResourceLocation.parse("example:trace"), 5);
        PurityGameTests.place(h, pos, MaterialPurity.set(new ItemStack(Items.IRON_ORE), 70, traces));
        h.assertTrue(MaterialPurity.impurities(PurityGameTests.drop(h, pos)).equals(traces), "Ore placement lost mineral IDs");
        h.setBlock(pos.east(), Blocks.AIR);
        h.setBlock(pos.west(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
        h.setBlock(pos.west(2), Blocks.REDSTONE_BLOCK);
        h.runAfterDelay(10, () -> {
            h.assertBlockPresent(Blocks.IRON_ORE, pos.east());
            var stack = PurityGameTests.drop(h, pos.east());
            h.assertTrue(MaterialPurity.get(stack) == 70 && MaterialPurity.impurities(stack).equals(traces),
                "Piston altered ore composition");
            h.succeed();
        });
    }
}
