package dev.createfaults.integration;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Mirror the 1.21.1 PlayerAdvancements.Data codec. Full equality, including order, not a hash or dirty flag. */
public final class PreparedProgress {
    private static final Codec<Map<ResourceLocation, AdvancementProgress>> CODEC =
        DataFixTypes.ADVANCEMENTS.wrapCodec(Codec.unboundedMap(ResourceLocation.CODEC, AdvancementProgress.CODEC),
            DataFixers.getDataFixer(), 1343);
    private static final int MAX_KEYS = 256, MAX_CRITERIA = 512;
    private final List<Step> steps;
    private final int version = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    private final ZoneId zone = ZoneId.systemDefault();
    private final byte[] bytes;
    private record Step(ResourceLocation id, boolean done, List<Criterion> criteria) {}
    private record Criterion(String name, Instant obtained) {}

    private PreparedProgress(List<Step> steps, byte[] bytes) {
        this.steps = steps;
        this.bytes = bytes;
    }

    public static PreparedProgress build(Map<AdvancementHolder, AdvancementProgress> progress, Gson gson) throws IOException {
        if (progress.size() > 4096) return null;
        var active = new LinkedHashMap<ResourceLocation, AdvancementProgress>();
        var steps = new ArrayList<Step>();
        int count = 0;
        for (var entry : progress.entrySet()) {
            var value = entry.getValue();
            if (!value.hasProgress()) continue;
            if (steps.size() >= MAX_KEYS || value.getClass() != AdvancementProgress.class) return null;
            var criteria = new ArrayList<Criterion>();
            for (var key : value.getCompletedCriteria()) {
                if (++count > MAX_CRITERIA || key.length() > 512) return null;
                criteria.add(new Criterion(key, value.getCriterion(key).getObtained()));
            }
            var id = entry.getKey().id();
            if (active.put(id, value) != null) return null;
            steps.add(new Step(id, value.isDone(), criteria));
        }
        JsonElement tree = CODEC.encodeStart(JsonOps.INSTANCE, active).getOrThrow();
        var writer = new PlayerJsonFiles.Preview();
        gson.toJson(tree, gson.newJsonWriter(writer));
        return new PreparedProgress(steps, writer.utf8());
    }

    /** Long-lived players can exceed the preview limits. Encode their current data at the common checkpoint. */
    public static byte[] atCheckpoint(Map<AdvancementHolder, AdvancementProgress> progress, Gson gson) throws IOException {
        var active = new LinkedHashMap<ResourceLocation, AdvancementProgress>();
        for (var entry : progress.entrySet()) {
            var value = entry.getValue();
            if (!value.hasProgress()) continue;
            if (value.getClass() != AdvancementProgress.class || active.put(entry.getKey().id(), value)!=null)
                return null;
        }
        var data = CODEC.encodeStart(JsonOps.INSTANCE, active).getOrThrow();
        var writer = new PlayerJsonFiles.Preview(PlayerJournal.MAX_JSON);
        gson.toJson(data, gson.newJsonWriter(writer));
        return writer.utf8();
    }

    /** Compare at capture time. Never use the preview if any source value changed. */
    public byte[] match(Map<AdvancementHolder, AdvancementProgress> current) {
        if (version != SharedConstants.getCurrentVersion().getDataVersion().getVersion()
            || !zone.equals(ZoneId.systemDefault()) || current.size() > 4096) return null;
        int i = 0;
        for (var entry : current.entrySet()) {
            var value = entry.getValue();
            if (!value.hasProgress()) continue;
            if (i == steps.size() || value.getClass() != AdvancementProgress.class) return null;
            var expected = steps.get(i++);
            if (!entry.getKey().id().equals(expected.id) || value.isDone() != expected.done) return null;
            int j = 0;
            for (var key : value.getCompletedCriteria()) {
                if (j == expected.criteria.size()) return null;
                var part = expected.criteria.get(j++);
                if (!key.equals(part.name) || !part.obtained.equals(value.getCriterion(key).getObtained())) return null;
            }
            if (j != expected.criteria.size()) return null;
        }
        return i == steps.size() ? bytes : null;
    }
}
