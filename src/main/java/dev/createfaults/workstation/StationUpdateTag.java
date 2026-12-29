package dev.createfaults.workstation;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import java.io.ByteArrayOutputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** One vanilla NBT payload per station broadcast, never shared between ticks or stations. */
final class StationUpdateTag extends CompoundTag {
    private final CompoundTag snapshot;
    private final byte[] payload;

    static CompoundTag wrap(CompoundTag source) {
        // Preserve third-party serializers, and avoid retaining a second copy of unusually large stacks.
        if (source.getClass() != CompoundTag.class || source.sizeInBytes() > 32 * 1024) return source;
        try {
            var bytes = new ByteArrayOutputStream(768);
            source.write(new DataOutputStream(bytes));
            if (bytes.size() > 32 * 1024) return source;
            // Preserve the original iteration order even for collision chains in the tag map.
            var values = new LinkedHashMap<String, Tag>();
            for (String key : source.getAllKeys()) values.put(key, source.get(key));
            return new StationUpdateTag(values, source.copy(), bytes.toByteArray());
        } catch (IOException e) {
            // Retain the normal packet encoder's error handling, including oversized UTF strings.
            return source;
        }
    }

    private StationUpdateTag(Map<String, Tag> values, CompoundTag snapshot, byte[] payload) {
        super(values);
        this.snapshot = snapshot;
        this.payload = payload;
    }

    @Override public void write(DataOutput output) throws IOException {
        // Other mods can change the outbound tag, including nested items and byte arrays.
        // Never cache a ByteBuf or registry access. Concurrent readers see immutable encoded bytes.
        if (snapshot.equals(this)) output.write(payload);
        else super.write(output);
    }
}
