package dev.createfaults.data;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.createfaults.CreateFaults;
import dev.createfaults.core.WearPolicy;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;

import java.util.HashMap;
import java.util.Map;

/** Data pack IDs of kind 'machine' are block IDs; materials/processes have their own IDs. */
public final class FaultProfiles extends SimpleJsonResourceReloadListener {
    public static final ResourceLocation DEFAULT = ResourceLocation.fromNamespaceAndPath("create_faults", "default");
    public record Material(double durability, double robustness, ResourceLocation scrap, int count) {}
    public record Process(double durabilityMultiplier, double robustnessMultiplier) {}
    public record Machine(ResourceLocation material, ResourceLocation process, double durabilityMultiplier,
                          double robustnessMultiplier, boolean enabled, WearPolicy policy) {}
    public record Resolved(double maximum, double robustness, ResourceLocation scrap, int scrapCount,
                           ResourceLocation material, ResourceLocation process, WearPolicy policy) {
        public Resolved {
            WearPolicy.requireRange(maximum, 1, 1e12, "resolved durability");
            WearPolicy.requireRange(robustness, .01, 1e6, "resolved robustness");
        }
    }
    private record Snapshot(Map<ResourceLocation, Material> materials, Map<ResourceLocation, Process> processes,
                            Map<ResourceLocation, Machine> machines) {}

    private static final Material FALLBACK_MATERIAL = new Material(72_000, 1,
        ResourceLocation.withDefaultNamespace("iron_nugget"), 4);
    private static final Process FALLBACK_PROCESS = new Process(1, 1);
    private static final Machine FALLBACK_MACHINE = new Machine(DEFAULT, DEFAULT, 1, 1, true, WearPolicy.DEFAULT);
    private static volatile Snapshot current = new Snapshot(Map.of(DEFAULT, FALLBACK_MATERIAL),
        Map.of(DEFAULT, FALLBACK_PROCESS), Map.of(DEFAULT, FALLBACK_MACHINE));

    public FaultProfiles() { super(new Gson(), "fault_profiles"); }

    public static Machine machine(Block block) {
        return current.machines.getOrDefault(BuiltInRegistries.BLOCK.getKey(block), current.machines.get(DEFAULT));
    }

    public static Resolved resolve(Block block, ResourceLocation materialOverride, ResourceLocation processOverride) {
        Snapshot snapshot = current;
        Machine machine = snapshot.machines.getOrDefault(BuiltInRegistries.BLOCK.getKey(block), snapshot.machines.get(DEFAULT));
        ResourceLocation materialId = materialOverride == null ? machine.material : materialOverride;
        ResourceLocation processId = processOverride == null ? machine.process : processOverride;
        Material material = snapshot.materials.get(materialId);
        Process process = snapshot.processes.get(processId);
        if (material == null || process == null) throw new IllegalArgumentException("Unknown material/process " + materialId + "/" + processId);
        return new Resolved(material.durability * machine.durabilityMultiplier * process.durabilityMultiplier,
            material.robustness * machine.robustnessMultiplier * process.robustnessMultiplier,
            material.scrap, material.count, materialId, processId, machine.policy);
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> resources, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, Material> materials = new HashMap<>(Map.of(DEFAULT, FALLBACK_MATERIAL));
        Map<ResourceLocation, Process> processes = new HashMap<>(Map.of(DEFAULT, FALLBACK_PROCESS));
        Map<ResourceLocation, Machine> machines = new HashMap<>(Map.of(DEFAULT, FALLBACK_MACHINE));
        try {
            for (var entry : resources.entrySet()) {
                JsonObject o = entry.getValue().getAsJsonObject();
                ResourceLocation id = entry.getKey();
                switch (GsonHelper.getAsString(o, "kind")) {
                    case "material" -> materials.put(id, new Material(number(o, "durability", 72_000, 1, 1e9),
                        number(o, "robustness", 1, .01, 1000), id(o, "scrap", "minecraft:iron_nugget"),
                        (int) number(o, "scrap_count", 4, 0, 64)));
                    case "process" -> processes.put(id, new Process(number(o, "durability_multiplier", 1, .01, 100),
                        number(o, "robustness_multiplier", 1, .01, 100)));
                    case "machine" -> machines.put(id, new Machine(id(o, "material", DEFAULT.toString()),
                        id(o, "process", DEFAULT.toString()), number(o, "durability_multiplier", 1, .01, 100),
                        number(o, "robustness_multiplier", 1, .01, 100), GsonHelper.getAsBoolean(o, "enabled", true),
                        new WearPolicy(number(o, "passive_wear_per_second", .01, 0, 1e6),
                            number(o, "work_wear_per_second", 1, 0, 1e6), number(o, "critical_ratio", .2, .001, .499),
                            number(o, "minimum_efficiency", .6, .01, 1), number(o, "min_failure_rate", .02, 0, 1000),
                            number(o, "max_failure_rate", .15, 0, 1000), (int) number(o, "repair_grace_ticks", 200, 0, 72000))));
                    default -> throw new IllegalArgumentException("Unknown profile kind in " + id);
                }
            }
            for (var entry : machines.entrySet()) {
                Machine m = entry.getValue();
                if (!materials.containsKey(m.material) || !processes.containsKey(m.process))
                    throw new IllegalArgumentException("Unresolved material/process in " + entry.getKey());
                Material material = materials.get(m.material);
                Process process = processes.get(m.process);
                WearPolicy.requireRange(material.durability * m.durabilityMultiplier * process.durabilityMultiplier, 1, 1e12, "resolved durability in " + entry.getKey());
                WearPolicy.requireRange(material.robustness * m.robustnessMultiplier * process.robustnessMultiplier, .01, 1e6, "resolved robustness in " + entry.getKey());
            }
            for (var material : materials.values()) {
                if (!BuiltInRegistries.ITEM.containsKey(material.scrap))
                    throw new IllegalArgumentException("Unknown scrap item " + material.scrap);
            }
            current = new Snapshot(Map.copyOf(materials), Map.copyOf(processes), Map.copyOf(machines));
            CreateFaults.LOGGER.info("Loaded {} materials, {} processes, {} machine profiles", materials.size(), processes.size(), machines.size());
        } catch (RuntimeException ex) {
            // Retain the entire last valid snapshot, never a partially applied pack.
            CreateFaults.LOGGER.error("Fault profile reload rejected; retaining previous profiles", ex);
        }
    }

    private static ResourceLocation id(JsonObject o, String key, String fallback) {
        return ResourceLocation.parse(GsonHelper.getAsString(o, key, fallback));
    }
    private static double number(JsonObject o, String key, double fallback, double min, double max) {
        return WearPolicy.requireRange(GsonHelper.getAsDouble(o, key, fallback), min, max, key);
    }
}
