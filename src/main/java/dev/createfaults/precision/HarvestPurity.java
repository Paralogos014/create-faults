package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.core.VeinSamples;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.level.PistonEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.*;

/** Generated ores carry a sample. Placed and moved blocks carry a complete, immutable composition. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class HarvestPurity {
    private static final AttachmentType<CompoundTag> PLACED = AttachmentType.builder(() -> new CompoundTag())
        .serialize(CompoundTag.CODEC, tag -> !tag.isEmpty()).build();

    @EventBusSubscriber(modid = CreateFaults.ID)
    public static final class Registration {
        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "vein_samples"), () -> OreVeins.SAMPLES);
            event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "placed_materials"), () -> PLACED);
        }
    }
    private HarvestPurity() {}

    // Player mining asks for loot after removal. Detach immediately so even a same-tick save
    // or Sable plot unload cannot persist a stale mark. Keep only that tick's loot context.
    private record Removed(BlockState state, Mark mark) {}
    private static final Map<ServerLevel, Map<BlockPos, Removed>> REMOVED = new IdentityHashMap<>();
    private record Move(BlockPos target, BlockState state, Mark mark) {}
    private static final Map<ServerLevel, Map<BlockPos, List<Move>>> MOVES = new IdentityHashMap<>();
    private record BlockedDrop(ServerLevel level, BlockPos pos, BlockState state, Mark mark) {}
    private static final ThreadLocal<BlockedDrop> BLOCKED_DROP = new ThreadLocal<>();

    private static String key(BlockPos pos) {
        return Integer.toString(OreVeins.key(pos));
    }

    private static boolean natural(BlockState state) {
        return Minerals.isOre(state) || state.is(BlockTags.LOGS) || state.is(Blocks.ANDESITE);
    }

    private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    // The original byte and short formats are preserved for unaccompanied materials.
    private static final int UNASSAYED = 101;
    public record Mark(int purity, int precision, Map<ResourceLocation, Integer> traces) {
        public Mark { traces = Map.copyOf(traces); }
        private Mark(Minerals.Assay assay) { this(assay.purity(), -1, assay.impurities()); }
    }
    private static final Mark INVALID = new Mark(0, -1, Map.of());

    public static void writeMark(CompoundTag tag, String key, Mark mark) {
        int packed = (mark.precision + 1) << 8 | mark.purity;
        if (!mark.traces.isEmpty()) {
            var record = new CompoundTag();
            record.putShort("grade", (short) packed);
            var traces = new CompoundTag();
            mark.traces.forEach((id, share) -> traces.putByte(id.toString(), share.byteValue()));
            record.put("traces", traces);
            tag.put(key, record);
        } else if (packed <= 100) tag.putByte(key, (byte) packed);
        else tag.putShort(key, (short) packed);
    }

    public static Mark readMark(CompoundTag tag, String key) {
        if (!tag.contains(key)) return null;
        int packed;
        CompoundTag traces = null;
        if (tag.contains(key, Tag.TAG_BYTE)) packed = tag.getByte(key);
        else if (tag.contains(key, Tag.TAG_SHORT)) packed = tag.getShort(key);
        else {
            var record = tag.getCompound(key);
            if (!record.contains("grade", Tag.TAG_SHORT) || !record.contains("traces", Tag.TAG_COMPOUND)) return INVALID;
            packed = record.getShort("grade");
            traces = record.getCompound("traces");
        }
        int purity = packed & 255, precision = (packed >> 8) - 1;
        if (packed < 0 || precision > 100 || purity > 100 && !(purity == UNASSAYED && precision >= 0 && traces == null))
            return INVALID;
        if (traces == null) return new Mark(purity, precision, Map.of());
        int room = 100 - purity;
        if (traces.size() == 0 || traces.size() > room) return INVALID;
        var map = new HashMap<ResourceLocation, Integer>();
        for (String name : traces.getAllKeys()) {
            var id = ResourceLocation.tryParse(name);
            int share = traces.getByte(name);
            if (!traces.contains(name, Tag.TAG_BYTE) || id == null || !name.equals(id.toString()) || share <= 0 || share > room)
                return INVALID;
            room -= share;
            map.put(id, share);
        }
        return new Mark(purity, precision, map);
    }

    private static Mark grade(ServerLevel level, BlockPos pos, BlockState state, ResourceLocation material) {
        var override = BLOCKED_DROP.get();
        if (override != null && override.level == level && override.pos.equals(pos) && state.is(override.state.getBlock()))
            return override.mark;
        var chunk = loaded(level, pos);
        if (chunk != null && chunk.hasData(PLACED)) {
            var mark = readMark(chunk.getData(PLACED), key(pos));
            if (mark != null) return mark;
        }
        var pending = REMOVED.get(level);
        var removed = pending == null ? null : pending.get(pos);
        if (removed != null && state.is(removed.state.getBlock()) && chunk != null && !chunk.getBlockState(pos).is(state.getBlock()))
            return removed.mark;
        if (!natural(state)) return null;

        // Noise veins, legacy chunks and non-feature deposits use stable 8x8x8 geological cells.
        long cell = BlockPos.asLong(pos.getX() >> 3, pos.getY() >> 3, pos.getZ() >> 3);
        int dimension = level.dimension().location().hashCode();
        if (Minerals.isOre(state)) {
            int sample = OreVeins.sampleAt(chunk, pos);
            if (sample < 0) sample = VeinSamples.sample(level.getSeed(), dimension, cell, material.hashCode());
            return new Mark(Minerals.assay(material, sample));
        }
        long salt = level.getSeed() ^ cell ^ ((long) dimension << 32);
        return new Mark(40 + 10 * Math.floorMod(VeinSamples.mix(salt), 5), -1, Map.of());
    }

    public static Mark capture(ServerLevel level, BlockPos pos, BlockState state) {
        var source = MaterialPurity.family(state.getBlock().asItem());
        return source == null ? null : grade(level, pos, state, source);
    }

    public static void restore(LevelChunk chunk, BlockPos pos, BlockState state, Mark mark) {
        if (mark == null || !(chunk.getLevel() instanceof ServerLevel level)
            || !chunk.getBlockState(pos).is(state.getBlock()) || MaterialPurity.family(state.getBlock().asItem()) == null) return;
        remember(level, chunk, pos, mark);
    }

    /** Obstructed Create disassembly drops the moving block without placing it. */
    public static void displaced(ServerLevel level, BlockPos pos, BlockState state, Mark mark, Runnable drop) {
        var previous = BLOCKED_DROP.get();
        BLOCKED_DROP.set(new BlockedDrop(level, pos, state, mark));
        try { drop.run(); }
        finally {
            if (previous == null) BLOCKED_DROP.remove();
            else BLOCKED_DROP.set(previous);
        }
    }

    public static void drops(BlockState state, LootParams.Builder params, List<ItemStack> drops) {
        if (drops.isEmpty()) return;
        var source = MaterialPurity.family(state.getBlock().asItem());
        if (source == null) return;
        var origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return;
        var mark = grade(params.getLevel(), BlockPos.containing(origin), state, source);
        if (mark == null) return;
        if (mark.traces.containsKey(source)) mark = INVALID;
        for (ItemStack stack : drops) {
            if (stack.isEmpty() || !source.equals(MaterialPurity.family(stack.getItem()))) continue;
            if (mark.purity != UNASSAYED && !MaterialPurity.has(stack))
                MaterialPurity.set(stack, mark.purity, mark.traces);
            if (source.equals(Minerals.ANDESITE_ALLOY) && mark.precision >= 0) AlloyPacking.write(stack, mark.precision);
        }
    }

    public static void placed(ServerLevel level, BlockPos pos, BlockState state, ItemStack stack) {
        var material = MaterialPurity.family(state.getBlock().asItem());
        if (material == null || !material.equals(MaterialPurity.family(stack.getItem()))) return;
        // Even unassayed, player-placed logs and Silk Touch ores must not acquire a fresh grade.
        int precision = material.equals(Minerals.ANDESITE_ALLOY) ? Precision.of(stack) : -1;
        if (precision < 0 && !natural(state) && !MaterialPurity.has(stack)) return;
        int purity = precision >= 0 && !MaterialPurity.has(stack) ? UNASSAYED : MaterialPurity.get(stack);
        remember(level, level.getChunkAt(pos), pos, new Mark(purity, precision, MaterialPurity.impurities(stack)));
    }

    private static void remember(ServerLevel level, LevelChunk chunk, BlockPos pos, Mark mark) {
        var samples = chunk.getExistingDataOrNull(OreVeins.SAMPLES);
        if (samples != null) samples.remove(OreVeins.key(pos));
        writeMark(chunk.getData(PLACED), key(pos), mark);
        chunk.setUnsaved(true);
        var pending = REMOVED.get(level);
        if (pending != null) pending.remove(pos);
    }

    public static void removed(ServerLevel level, BlockPos pos, BlockState old, BlockState replacement) {
        if (old.isAir() || old.is(replacement.getBlock())) return;
        var source = MaterialPurity.family(old.getBlock().asItem());
        if (source == null && !old.is(Blocks.MOVING_PISTON)) return;
        var chunk = loaded(level, pos);
        if (chunk == null) return;
        // Stripping a log in place retains its material, as does a piston finishing its move.
        var target = MaterialPurity.family(replacement.getBlock().asItem());
        if (target != null && (target.equals(source) || old.is(Blocks.MOVING_PISTON))) return;
        var marks = chunk.getExistingDataOrNull(PLACED);
        var mark = marks == null ? null : readMark(marks, key(pos));
        if (mark != null) {
            marks.remove(key(pos));
            if (marks.isEmpty()) chunk.removeData(PLACED);
            else chunk.setUnsaved(true);
        }
        var samples = chunk.getExistingDataOrNull(OreVeins.SAMPLES);
        int sample = samples == null ? -1 : samples.remove(OreVeins.key(pos));
        if (sample >= 0) chunk.setUnsaved(true);
        if (source == null || !(replacement.isAir() || !replacement.getFluidState().isEmpty())) return;
        if (mark == null && sample >= 0 && Minerals.isOre(old)) mark = new Mark(Minerals.assay(source, sample));
        if (mark != null)
            REMOVED.computeIfAbsent(level, ignored -> new HashMap<>()).put(pos.immutable(), new Removed(old, mark));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void pistonStart(PistonEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var helper = event.getStructureHelper();
        if (helper == null || !helper.resolve()) return;
        var moves = new ArrayList<Move>();
        for (var pos : helper.getToPush()) {
            BlockState state = level.getBlockState(pos);
            var mark = capture(level, pos, state);
            if (mark != null) moves.add(new Move(pos.relative(helper.getPushDirection()), state, mark));
        }
        if (!moves.isEmpty()) MOVES.computeIfAbsent(level, ignored -> new HashMap<>()).put(event.getPos().immutable(), moves);
    }

    @SubscribeEvent
    public static void pistonEnd(PistonEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var pending = MOVES.get(level);
        if (pending == null) return;
        var moves = pending.remove(event.getPos());
        if (moves == null) return;
        for (Move move : moves) {
            if (level.getBlockEntity(move.target) instanceof PistonMovingBlockEntity piston
                && !piston.isSourcePiston() && piston.getMovedState().is(move.state.getBlock()))
                remember(level, level.getChunkAt(move.target), move.target, move.mark);
        }
    }

    @SubscribeEvent
    public static void after(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        MOVES.remove(level);
        REMOVED.remove(level);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            REMOVED.remove(level);
            MOVES.remove(level);
        }
    }
}
