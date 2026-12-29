package dev.createfaults.precision;

import dev.createfaults.api.Minerals;
import dev.createfaults.core.VeinSamples;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;

/** A cursor is scoped to one ore feature call, never shared between decorations or threads. */
public final class OreVeins {
    static final AttachmentType<VeinSamples> SAMPLES = AttachmentType.builder(VeinSamples::new)
        .serialize(new IAttachmentSerializer<IntArrayTag, VeinSamples>() {
            @Override public VeinSamples read(IAttachmentHolder owner, IntArrayTag tag, HolderLookup.Provider provider) {
                ChunkAccess chunk = (ChunkAccess) owner;
                return VeinSamples.load(tag.getAsIntArray(), chunk.getMinBuildHeight(), chunk.getHeight());
            }
            @Override public IntArrayTag write(VeinSamples samples, HolderLookup.Provider provider) {
                int[] data = samples.snapshot();
                return data.length == 0 ? null : new IntArrayTag(data);
            }
        }).copyHandler((samples, owner, provider) -> samples.copy()).build();

    private final int sample;
    private ChunkAccess chunk;
    private VeinSamples samples;

    private OreVeins(WorldGenLevel world, BlockPos first, BlockState state) {
        // Neither read nor advance the terrain generator's random stream.
        var mineral = Minerals.family(state.getBlock().asItem());
        sample = VeinSamples.sample(world.getSeed(), world.getLevel().dimension().location().hashCode(),
            first.asLong(), mineral == null ? 0 : mineral.hashCode());
    }

    static int key(BlockPos pos) {
        return (pos.getY() << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
    }

    /** Read only. Does not generate chunks, initialize attachments or derive a fallback sample. */
    public static int sampleCount(ChunkAccess chunk) {
        var samples = chunk.getExistingDataOrNull(SAMPLES);
        return samples == null ? 0 : samples.size();
    }

    public static int sampleAt(ChunkAccess chunk, BlockPos pos) {
        if (chunk == null || chunk.getPos().x != pos.getX() >> 4 || chunk.getPos().z != pos.getZ() >> 4) return -1;
        var samples = chunk.getExistingDataOrNull(SAMPLES);
        return samples == null ? -1 : samples.get(key(pos));
    }

    public static OreVeins mark(WorldGenLevel world, BlockPos pos, BlockState state, OreVeins cursor) {
        if (!Minerals.isOre(state)) return cursor; // Also called for dirt, gravel and other non-ore features.
        if (cursor == null) cursor = new OreVeins(world, pos, state);
        cursor.record(world, pos, state);
        return cursor;
    }

    private void record(WorldGenLevel world, BlockPos pos, BlockState state) {
        if (chunk == null || chunk.getPos().x != pos.getX() >> 4 || chunk.getPos().z != pos.getZ() >> 4) {
            // BulkSectionAccess just wrote this exact chunk. Never search surrounding chunks.
            chunk = world.getChunk(pos);
            samples = null;
        }
        if (chunk instanceof ImposterProtoChunk && !chunk.getBlockState(pos).is(state.getBlock())) return;
        if (samples == null) {
            // NeoForge's attachment map is lazy. ImposterProtoChunk and LevelChunk share its owner.
            synchronized (chunk.getAttachmentHolder()) {
                samples = chunk.getData(SAMPLES);
            }
        }
        samples.put(key(pos), sample);
        chunk.setUnsaved(true);
    }
}
