package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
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
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.level.PistonEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.*;

/** Natural batches are seed-derived. Only materials put back into the world need saved data. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class HarvestPurity {
    private static final AttachmentType<CompoundTag> PLACED = AttachmentType.builder(() -> new CompoundTag())
        .serialize(CompoundTag.CODEC, tag -> !tag.isEmpty()).build();

    @EventBusSubscriber(modid = CreateFaults.ID)
    public static final class Registration {
        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "placed_materials"), () -> PLACED);
        }
    }
    private HarvestPurity() {}

    // Player mining asks for loot after removal. Detach immediately so even a same-tick save
    // or Sable plot unload cannot persist a stale mark. Keep only that tick's loot context.
    private record Removed(BlockState state, int purity) {}
    private static final Map<ServerLevel, Map<BlockPos, Removed>> REMOVED = new IdentityHashMap<>();
    private record Move(BlockPos target, BlockState state, int purity) {}
    private static final Map<ServerLevel, Map<BlockPos, List<Move>>> MOVES = new IdentityHashMap<>();
    private record BlockedDrop(ServerLevel level, BlockPos pos, BlockState state, int purity) {}
    private static final ThreadLocal<BlockedDrop> BLOCKED_DROP = new ThreadLocal<>();

    private static String key(BlockPos pos) {
        return Integer.toString((pos.getY() << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15));
    }

    private static boolean natural(BlockState state) {
        return state.is(Tags.Blocks.ORES) || state.is(BlockTags.LOGS) || state.is(Blocks.ANDESITE)
            || state.is(Blocks.ANCIENT_DEBRIS) || state.is(Blocks.RAW_IRON_BLOCK)
            || state.is(Blocks.RAW_COPPER_BLOCK) || state.is(Blocks.RAW_GOLD_BLOCK);
    }

    private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    // Most marks need one byte. An alloy block also carries its weakest part's precision
    // in the high byte (zero means absent), in the same entry across all movement paths.
    private static final int UNASSAYED = 101;
    public static void writeMark(CompoundTag tag, String key, int mark) {
        if (mark <= 100) tag.putByte(key, (byte) mark);
        else tag.putShort(key, (short) mark);
    }

    public static int readMark(CompoundTag tag, String key) {
        if (tag.contains(key, Tag.TAG_BYTE)) return Mth.clamp(tag.getByte(key), 0, 100);
        if (!tag.contains(key, Tag.TAG_SHORT)) return -1;
        int mark = tag.getShort(key);
        return mark > 0 && (mark & 255) <= UNASSAYED && (mark >> 8) <= 101 ? mark : 0;
    }

    private static int grade(ServerLevel level, BlockPos pos, BlockState state) {
        var override = BLOCKED_DROP.get();
        if (override != null && override.level == level && override.pos.equals(pos) && state.is(override.state.getBlock()))
            return override.purity;
        var chunk = loaded(level, pos);
        if (chunk != null && chunk.hasData(PLACED)) {
            int mark = readMark(chunk.getData(PLACED), key(pos));
            if (mark >= 0) return mark;
        }
        var pending = REMOVED.get(level);
        var removed = pending == null ? null : pending.get(pos);
        if (removed != null && state.is(removed.state.getBlock()) && chunk != null && !chunk.getBlockState(pos).is(state.getBlock()))
            return removed.purity;
        if (!natural(state)) return -1;
        // Eight-block cells keep nearby vein/tree drops stackable. A different tool, Fortune
        // level, loot preview or repeated call for the same position never rerolls the grade.
        long cell = BlockPos.asLong(pos.getX() >> 3, pos.getY() >> 3, pos.getZ() >> 3);
        long salt = level.getSeed() ^ cell ^ ((long) level.dimension().location().hashCode() << 32);
        salt = (salt ^ (salt >>> 30)) * 0xbf58476d1ce4e5b9L;
        salt = (salt ^ (salt >>> 27)) * 0x94d049bb133111ebL;
        return 40 + 10 * Math.floorMod(salt ^ (salt >>> 31), 5);
    }

    public static int capture(ServerLevel level, BlockPos pos, BlockState state) {
        if (MaterialPurity.family(state.getBlock().asItem()) == null) return -1;
        return grade(level, pos, state);
    }

    public static void restore(LevelChunk chunk, BlockPos pos, BlockState state, int purity) {
        if (purity < 0 || !(chunk.getLevel() instanceof ServerLevel level)
            || !chunk.getBlockState(pos).is(state.getBlock()) || MaterialPurity.family(state.getBlock().asItem()) == null) return;
        remember(level, chunk, pos, purity);
    }

    /** Obstructed Create disassembly drops the moving block without placing it. */
    public static void displaced(ServerLevel level, BlockPos pos, BlockState state, int purity, Runnable drop) {
        var previous = BLOCKED_DROP.get();
        BLOCKED_DROP.set(new BlockedDrop(level, pos, state, purity));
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
        int mark = grade(params.getLevel(), BlockPos.containing(origin), state);
        if (mark < 0) return;
        int purity = mark & 255;
        int precision = (mark >> 8) - 1;
        for (ItemStack stack : drops) {
            if (stack.isEmpty() || MaterialPurity.family(stack.getItem()) != source) continue;
            if (purity != UNASSAYED && !MaterialPurity.has(stack)) MaterialPurity.set(stack, purity);
            if (source == MaterialPurity.Family.ANDESITE_ALLOY && precision >= 0) AlloyPacking.write(stack, precision);
        }
    }

    public static void placed(ServerLevel level, BlockPos pos, BlockState state, ItemStack stack) {
        var material = MaterialPurity.family(state.getBlock().asItem());
        if (material == null || material != MaterialPurity.family(stack.getItem())) return;
        // Even unassayed, player-placed logs and Silk Touch ores must not acquire a fresh grade.
        int precision = material == MaterialPurity.Family.ANDESITE_ALLOY ? Precision.of(stack) : -1;
        if (precision >= 0) {
            int purity = MaterialPurity.has(stack) ? MaterialPurity.get(stack) : UNASSAYED;
            remember(level, pos, ((precision + 1) << 8) | purity);
        } else if (natural(state) || MaterialPurity.has(stack)) remember(level, pos, MaterialPurity.get(stack));
    }

    private static void remember(ServerLevel level, BlockPos pos, int purity) {
        remember(level, level.getChunkAt(pos), pos, purity);
    }

    private static void remember(ServerLevel level, LevelChunk chunk, BlockPos pos, int purity) {
        writeMark(chunk.getData(PLACED), key(pos), purity);
        chunk.setUnsaved(true);
        var pending = REMOVED.get(level);
        if (pending != null) pending.remove(pos);
    }

    public static void removed(ServerLevel level, BlockPos pos, BlockState old, BlockState replacement) {
        if (old.isAir() || old.is(replacement.getBlock())) return;
        var source = MaterialPurity.family(old.getBlock().asItem());
        if (source == null && !old.is(Blocks.MOVING_PISTON)) return;
        var chunk = loaded(level, pos);
        if (chunk == null || !chunk.hasData(PLACED)) return;
        CompoundTag marks = chunk.getData(PLACED);
        String key = key(pos);
        int purity = readMark(marks, key);
        if (purity < 0) return;
        // Stripping a log in place retains its material, as does a piston finishing its move.
        var target = MaterialPurity.family(replacement.getBlock().asItem());
        if (target != null && (source == target || old.is(Blocks.MOVING_PISTON))) return;
        marks.remove(key);
        if (marks.isEmpty()) chunk.removeData(PLACED);
        else chunk.setUnsaved(true);
        if (source != null && (replacement.isAir() || !replacement.getFluidState().isEmpty()))
            REMOVED.computeIfAbsent(level, ignored -> new HashMap<>()).put(pos.immutable(), new Removed(old, purity));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void pistonStart(PistonEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var helper = event.getStructureHelper();
        if (helper == null || !helper.resolve()) return;
        var moves = new ArrayList<Move>();
        for (var pos : helper.getToPush()) {
            BlockState state = level.getBlockState(pos);
            if (MaterialPurity.family(state.getBlock().asItem()) == null) continue;
            int purity = grade(level, pos, state);
            if (purity >= 0) moves.add(new Move(pos.relative(helper.getPushDirection()), state, purity));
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
                remember(level, move.target, move.purity);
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
