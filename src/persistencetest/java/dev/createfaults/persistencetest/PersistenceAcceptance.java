package dev.createfaults.persistencetest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.ContraptionWear;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** Real DedicatedServer acceptance across separate JVMs, including abrupt termination probes. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class PersistenceAcceptance {
    private static final Path MANIFEST = Path.of("faults-persistence.nbt");
    private static final String PHASE = System.getProperty("faults.persistencePhase", "seed");
    private static final BlockPos BASE = new BlockPos(1026, 80, 1026);
    private static final BlockPos BEARING = BASE.east(16);
    private static final BlockPos ITEM_CHEST = BASE.west(2);
    private static final BlockPos MIXER = BASE.east(4);
    private static final BlockPos[] PARTS = {BlockPos.ZERO, new BlockPos(1, 0, 0), new BlockPos(2, 0, 0)};
    private static final Map<String, BlockPos> blocks = new LinkedHashMap<>();
    private static CompoundTag manifest;
    private static ServerLevel level;
    private static UUID contraptionId;
    private static UUID subLevelId;
    private static boolean entityVerified, complete, failed;
    private static int ticks;
    private static boolean seedPhase() { return PHASE.equals("seed") || PHASE.equals("preset_seed"); }

    public static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static FaultBehaviour fault(ServerLevel world, BlockPos pos) {
        check(world.getBlockEntity(pos) instanceof SmartBlockEntity, "Missing machine at " + pos);
        var f = ((SmartBlockEntity) world.getBlockEntity(pos)).getBehaviour(FaultBehaviour.TYPE);
        check(f != null && f.ensureState(), "Missing fault state at " + pos);
        return f;
    }
    private static void condition(FaultBehaviour f, int index) {
        var data = f.snapshot();
        data.putDouble("durability", data.getDouble("maximum") * (.31 + index * .07));
        data.putBoolean("jammed", index != 0);
        data.putInt("grace", 0);
        f.restoreSnapshot(data);
        if (index == 2) {
            check(f.repairPortable(), "Repair fixture failed");
            // A partially used protection period, not the default value, detects accidental renewal.
            for (int i = 0; i < 37; i++) f.tickPortable(false, 0);
        }
    }
    private static void force(BlockPos pos) {
        // Re-adding the same ticket on 1.21.1 clears the SavedData dirty flag for the entire set.
        var chunk = new net.minecraft.world.level.ChunkPos(pos);
        if (!level.getForcedChunks().contains(chunk.toLong())) level.setChunkForced(chunk.x, chunk.z, true);
    }

    @SubscribeEvent public static void start(ServerStartedEvent event) {
        if (System.getProperty("faults.persistencePhase") == null || PHASE.startsWith("mineral_")
            || PHASE.startsWith("player_probe_") || PHASE.startsWith("transfer_") || PHASE.equals("load_test")) return;
        level = event.getServer().overworld();
        try {
            if (seedPhase()) {
                check(!Files.exists(MANIFEST), "Seed requires a fresh test directory");
                force(BASE); force(BEARING);
                force(ITEM_CHEST);
                level.setBlockAndUpdate(ITEM_CHEST,Blocks.CHEST.defaultBlockState());
                var input=AllBlocks.COGWHEEL.asStack();MachineItems.initialize(input);
                var worn=MachineItems.snapshot(input);worn.putDouble("durability",worn.getDouble("maximum")*.7);worn.putBoolean("jammed",true);worn.putInt("grace",73);
                var parent=input.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();parent.put(FaultBehaviour.KEY,worn);input.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(parent));
                var recipe=new ShapelessRecipe("",CraftingBookCategory.MISC,AllBlocks.MECHANICAL_PRESS.asStack(),net.minecraft.core.NonNullList.of(Ingredient.EMPTY,Ingredient.of(AllBlocks.COGWHEEL.asItem())));
                var crafted=recipe.assemble(CraftingInput.of(1,1,List.of(input)),level.registryAccess());
                check(MachineItems.snapshot(crafted).getDouble("durability")==MachineItems.snapshot(crafted).getDouble("maximum")*.7,"Restart item fixture did not inherit wear");
                ((net.minecraft.world.level.block.entity.ChestBlockEntity)level.getBlockEntity(ITEM_CHEST)).setItem(0,crafted);
                var blank=dev.createfaults.precision.MaterialPurity.set(CreateFaults.BLANK.toStack(),100);
                var bushing=MachineItems.craft(CreateFaults.BUSHING.toStack(),List.of(blank));
                ((net.minecraft.world.level.block.entity.ChestBlockEntity)level.getBlockEntity(ITEM_CHEST)).setItem(1,bushing);
                for (int i = 0; i < 3; i++) {
                    var pos = BASE.south(i * 2);
                    level.setBlockAndUpdate(pos, AllBlocks.MECHANICAL_PRESS.getDefaultState());
                    blocks.put("static_" + i, pos);
                }
                level.setBlockAndUpdate(BEARING, AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
                level.setBlockAndUpdate(BEARING.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
                for (int i = 0; i < 3; i++) {
                    level.setBlockAndUpdate(BEARING.above().east(i), AllBlocks.MECHANICAL_CRAFTER.getDefaultState());
                    // Slime connects the full crafting row to the bearing.
                    level.setBlockAndUpdate(BEARING.above(2).east(i), Blocks.SLIME_BLOCK.defaultBlockState());
                }
                if (!PHASE.startsWith("preset_")) StationRecovery.seed(level, BASE, false);
                if (!PHASE.startsWith("preset_")) WorkshopRecovery.seed(level, BASE, false);
                if (ModList.get().isLoaded("aeronautics")) assembleSable();
                if (PHASE.equals("preset_seed")) {
                    level.setBlockAndUpdate(MIXER,dev.createfaults.workstation.Workstations.BLENDER.get().defaultBlockState());
                    var station=(dev.createfaults.workstation.MaterialStationEntity)level.getBlockEntity(MIXER);
                    station.setSetting(3);
                    station.setRedstoneControl(true);
                    var copper=net.minecraft.world.item.Items.COPPER_INGOT;
                    station.inventory().insertItem(0,dev.createfaults.precision.MaterialPurity.set(new net.minecraft.world.item.ItemStack(copper,3),61),false);
                    station.inventory().insertItem(1,dev.createfaults.precision.MaterialPurity.set(new net.minecraft.world.item.ItemStack(copper,7),80),false);
                    level.setBlockAndUpdate(MIXER.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
                    ((com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity)level.getBlockEntity(MIXER.below())).generatedSpeed.setValue(64);
                    int checked = 0;
                    for (var block : BuiltInRegistries.BLOCK) {
                        var policy = dev.createfaults.data.FaultProfiles.machine(block).policy();
                        check(policy.repairGraceTicks() == 1200 && Math.abs(policy.minFailureRate()-1.0/1200)<1e-12 && Math.abs(policy.maxFailureRate()-1.0/180)<1e-12, "Candidate policy did not load for " + BuiltInRegistries.BLOCK.getKey(block));
                        checked++;
                    }
                    CreateFaults.LOGGER.info("FAULTS_PRESET_POLICIES_PASSED resolvedBlocks={}", checked);
                }
                CreateFaults.LOGGER.info("FAULTS_PERSISTENCE_STARTED phase={} pid={}", PHASE, ProcessHandle.current().pid());
            } else {
                manifest = NbtIo.readCompressed(MANIFEST, NbtAccounter.unlimitedHeap());
                check(manifest.getLong("pid") != ProcessHandle.current().pid(), "Restart reused the same JVM");
                check(manifest.getLong("gameTime") == level.getGameTime(), "World clock was reset instead of loaded");
                check(manifest.getBoolean("aeronautics") == ModList.get().isLoaded("aeronautics"), "Changed mod set during restart");
                contraptionId = manifest.getUUID("contraption");
                if (manifest.hasUUID("sublevel")) subLevelId = manifest.getUUID("sublevel");
                force(BASE);
                force(BEARING);
                if (subLevelId != null) force(BASE.east(48));
                if (!PHASE.startsWith("preset_")) {
                    // Check the stations first. A corrupt file must actually affect its intended fixture.
                    check(manifest.contains("stations"), "Missing workstations in test baseline");
                    if (PHASE.equals("probe_region") || PHASE.startsWith("probe_sable_")) {
                        boolean plot = PHASE.startsWith("probe_sable_");
                        BlockPos origin = plot ? BlockPos.of(manifest.getCompound("blocks").getCompound("sable_0").getLong("pos")) : BASE;
                        for (BlockPos pos : List.of(origin.east(), origin.east(2), origin.east(2).south()))
                            check(!(level.getBlockEntity(pos) instanceof dev.createfaults.workstation.MaterialStationEntity),
                                "Truncated file unexpectedly retained a station at " + pos);
                        if (manifest.contains("workshop")) WorkshopRecovery.verifyDamage(level, origin);
                        CreateFaults.LOGGER.info("FAULTS_STATION_DAMAGE_OBSERVED phase={} missing=3", PHASE);
                        throw new AssertionError("Storage damage removed the complete station group");
                    }
                    StationRecovery.verify(level, manifest);
                    WorkshopRecovery.verify(level, manifest);
                }
                if(manifest.contains("crafted_item")) {
                    force(ITEM_CHEST);
                    var item=((net.minecraft.world.level.block.entity.ChestBlockEntity)level.getBlockEntity(ITEM_CHEST)).getItem(0);
                    check(item.save(level.registryAccess()).equals(manifest.get("crafted_item")),"Restart reset crafted item components");
                    MachineItems.initialize(item);
                    check(item.save(level.registryAccess()).equals(manifest.get("crafted_item")),"Inventory initialization rewrote saved manufacturing attributes");
                    check(item.isBarVisible()&&item.getBarWidth()==9&&MachineItems.snapshot(item).getInt("grace")==73&&MachineItems.snapshot(item).getBoolean("jammed"),"Restart item bar/fault/protection mismatch");
                    CreateFaults.LOGGER.info("FAULTS_CRAFTED_ITEM_RESTART_EXACT phase={} state={}",PHASE,MachineItems.snapshot(item));
                    if (manifest.contains("bushing")) {
                        var part=((net.minecraft.world.level.block.entity.ChestBlockEntity)level.getBlockEntity(ITEM_CHEST)).getItem(1);
                        check(part.save(level.registryAccess()).equals(manifest.get("bushing"))
                            && dev.createfaults.precision.Precision.of(part)==10 && dev.createfaults.precision.MaterialPurity.get(part)==100,
                            "Restart reset part precision or purity");
                        check(MachineItems.snapshot(item).getInt("version")==2 && dev.createfaults.precision.Precision.of(item)==9,
                            "Restart reset crafted press precision");
                        CreateFaults.LOGGER.info("FAULTS_QUALITY_RESTART_EXACT press=9 bushing=10 purity=100");
                    }
                }
                var records = manifest.getCompound("blocks");
                // ServerStarted runs before the first tick. Compare complete NBT with no timing tolerance.
                for (String name : records.getAllKeys()) {
                    var record = records.getCompound(name);
                    var pos = BlockPos.of(record.getLong("pos"));
                    blocks.put(name, pos);
                    check(record.getCompound("state").equals(fault(level, pos).snapshot()), "Restart changed " + name + " at " + pos);
                }
                level.getChunk(BEARING);
                CreateFaults.LOGGER.info("FAULTS_RESTART_BLOCKS_EXACT phase={} blocks={} clock={} pid={}", PHASE, blocks.size(), level.getGameTime(), ProcessHandle.current().pid());
                if (PHASE.equals("preset_removed")) {
                    var station=(dev.createfaults.workstation.MaterialStationEntity)level.getBlockEntity(MIXER);
                    check(stationState(station).equals(manifest.get("panel")),
                        "Restart changed panel from " + manifest.get("panel") + " to " + stationState(station));
                    check(fault(level,MIXER).snapshot().equals(manifest.get("panel_wear")), "Restart changed blender wear");
                    check(station.setting()==3 && station.redstoneControl() && station.effectiveSetting()==3
                        && station.targetPurity()==74 && station.progress()>0 && station.progressPercent()<100,
                        "Expected a partially processed 3:7 batch with redstone enabled");
                    CreateFaults.LOGGER.info("FAULTS_PANEL_RESTART_EXACT ratio=3:7 redstone=true progress={} purity=74",station.progress());
                    var pos = BASE.west(3);
                    level.setBlockAndUpdate(pos, AllBlocks.MECHANICAL_PRESS.getDefaultState());
                    check(fault(level,pos).snapshot().getCompound("policy").getInt("grace") == 200, "New machine did not return to default policy");
                    check(fault(level,blocks.get("static_2")).snapshot().getCompound("policy").getInt("grace") == 1200, "Removing preset rewrote an existing machine");
                    CreateFaults.LOGGER.info("FAULTS_PRESET_REMOVAL_PASSED oldGracePolicy=1200 newGracePolicy=200");
                }
            }
        } catch (Throwable failure) { fail(event.getServer(), failure); }
    }

    @SubscribeEvent public static void entityLoaded(EntityJoinLevelEvent event) {
        if (manifest == null || !(event.getEntity() instanceof AbstractContraptionEntity entity) || !entity.getUUID().equals(contraptionId)) return;
        try {
            check(event.loadedFromDisk(), "Contraption was recreated instead of read from disk");
            for (int i = 0; i < PARTS.length; i++) {
                var data = entity.getContraption().getBlocks().get(PARTS[i]).nbt().getCompound(FaultBehaviour.KEY);
                check(manifest.getCompound("native_" + i).equals(data), "Restart changed native part " + i);
            }
            entityVerified = true;
            CreateFaults.LOGGER.info("FAULTS_RESTART_ENTITY_EXACT phase={} uuid={}", PHASE, contraptionId);
        } catch (Throwable failure) { fail(event.getLevel().getServer(), failure); }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (level == null || failed || complete) return;
        try {
            ticks++;
            if (ticks < 35) return;
            var bearing = (MechanicalBearingBlockEntity) level.getBlockEntity(BEARING);
            var entity = bearing.getMovedContraption();
            if (entity == null) {
                if (ticks >= 300 && PHASE.equals("probe_entities")) {
                    if (manifest.contains("workshop")) WorkshopRecovery.lostDrop(level);
                    check(!entityVerified && level.getEntity(contraptionId) == null,
                        "Entity survived truncation but did not tick");
                    CreateFaults.LOGGER.info("FAULTS_ENTITY_DAMAGE_OBSERVED phase={} uuid={}", PHASE, contraptionId);
                }
                check(ticks < 300, "Native entity did not attach to its bearing after load"); return;
            }
            if (!PHASE.startsWith("preset_")) WorkshopRecovery.collect(level);
            if (seedPhase() || PHASE.startsWith("arm_")) {
                contraptionId = entity.getUUID();
                for (var entry : blocks.entrySet()) condition(fault(level, entry.getValue()), Integer.parseInt(entry.getKey().substring(entry.getKey().lastIndexOf('_') + 1)));
                for (int i = 0; i < PARTS.length; i++) condition(ContraptionWear.of(entity).get(PARTS[i]), i);
                if (!PHASE.startsWith("preset_")) StationRecovery.arm(level);
                if (!PHASE.startsWith("preset_")) WorkshopRecovery.prime(level);
                // Halt immediately: the entity save hook must flush even without another entity tick.
            } else {
                check(entityVerified && contraptionId.equals(entity.getUUID()), "Native UUID or on-disk state not verified");
                check(fault(level, blocks.get("static_1")).state().jammed(), "Loaded fault cleared itself");
                check(ContraptionWear.of(entity).get(PARTS[1]).state().jammed(), "Loaded native fault cleared itself");
                check(fault(level, blocks.get("static_2")).state().graceTicks() > 0, "Loaded grace expired unexpectedly");
            }
            if (subLevelId != null) check(sableBody(subLevelId) != null, "Sable body UUID missing after restart");
            if (PHASE.equals("continue_work")) {
                if (!StationRecovery.continueWork(level, manifest, ticks)) return;
                complete = true;
                event.getServer().halt(false);
                return;
            }
            if (PHASE.startsWith("save_")) {
                for (var pos : blocks.values()) changeUncommitted(fault(level, pos));
                for (var pos : PARTS) changeUncommitted(ContraptionWear.of(entity).get(pos));
                ContraptionWear.of(entity).flush();
                StationRecovery.changeUncommitted(level);
                recordDirty(manifest);
                SaveInterruptionProbe.armed = true;
                CreateFaults.LOGGER.info("FAULTS_SAVE_STARTED phase={}", PHASE);
                event.getServer().saveEverything(false, true, true);
                throw new AssertionError("Save returned without reaching the requested storage failpoint");
            }
            if (PHASE.startsWith("arm_")) {
                armCrash(event.getServer(), entity);
                return;
            }
            complete = true;
            event.getServer().halt(false);
        } catch (Throwable failure) { fail(event.getServer(), failure); }
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        if (level == null || failed || !complete) return;
        if (PHASE.equals("continue_work")) return; // All lots were extracted. Keep the original comparison file.
        try {
            var next = capture();
            check(next.getCompound("native_2").getInt("grace") > 0, "Fixture no longer tests protection persistence");
            writeDurably(next, MANIFEST);
            CreateFaults.LOGGER.info("FAULTS_PERSISTENCE_PASSED phase={} blocks={} nativeParts={} grace={}", PHASE, blocks.size(), PARTS.length, next.getCompound("native_2").getInt("grace"));
        } catch (Throwable failure) { fail(event.getServer(), failure); }
    }
    private static CompoundTag stationState(dev.createfaults.workstation.MaterialStationEntity station) {
        var saved=station.saveWithFullMetadata(level.registryAccess());
        var panel=new CompoundTag();
        for(var key:saved.getAllKeys()) if(key.startsWith("Material")) panel.put(key,saved.get(key).copy());
        return panel;
    }
    private static CompoundTag capture() {
        var next = new CompoundTag();
        next.putLong("pid", ProcessHandle.current().pid());
        next.putLong("gameTime", level.getGameTime());
        next.putBoolean("aeronautics", ModList.get().isLoaded("aeronautics"));
        if (PHASE.startsWith("preset_")) {
            var station=(dev.createfaults.workstation.MaterialStationEntity)level.getBlockEntity(MIXER);
            next.put("panel",stationState(station));
            next.put("panel_wear",fault(level,MIXER).snapshot());
        }
        if(level.getBlockEntity(ITEM_CHEST) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
            next.put("crafted_item",chest.getItem(0).save(level.registryAccess()));
            if(!chest.getItem(1).isEmpty()) next.put("bushing",chest.getItem(1).save(level.registryAccess()));
        }
        next.putUUID("contraption", contraptionId);
        if (subLevelId != null) next.putUUID("sublevel", subLevelId);
        if (!PHASE.startsWith("preset_")) StationRecovery.capture(level, next);
        if (!PHASE.startsWith("preset_")) WorkshopRecovery.capture(level, next);
        var records = new CompoundTag();
        for (var entry : blocks.entrySet()) {
            var record = new CompoundTag();
            record.putLong("pos", entry.getValue().asLong());
            record.put("state", fault(level, entry.getValue()).snapshot());
            records.put(entry.getKey(), record);
        }
        next.put("blocks", records);
        var entity = (AbstractContraptionEntity) level.getEntity(contraptionId);
        for (int i = 0; i < PARTS.length; i++) next.put("native_" + i, ContraptionWear.of(entity).get(PARTS[i]).snapshot());
        return next;
    }
    private static void writeDurably(CompoundTag tag, Path path) throws java.io.IOException {
        var temporary = path.resolveSibling(path.getFileName() + ".tmp");
        NbtIo.writeCompressed(tag, temporary);
        try (var file = FileChannel.open(temporary, StandardOpenOption.WRITE)) { file.force(true); }
        Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    private static void changeUncommitted(FaultBehaviour fault) {
        var state = fault.snapshot();
        state.putDouble("durability", state.getDouble("durability") - 123);
        state.putBoolean("jammed", !state.getBoolean("jammed"));
        state.putInt("grace", state.getInt("grace") > 0 ? 0 : 97);
        fault.restoreSnapshot(state);
    }
    private static void recordDirty(CompoundTag committed) throws java.io.IOException {
        WorkshopRecovery.dirty(level);
        var unsaved = capture();
        check(!unsaved.getCompound("native_2").equals(committed.getCompound("native_2")), "Uncommitted native state did not change");
        var previous = committed.getCompound("stations");
        var dirty = unsaved.getCompound("stations");
        check(previous.size() == (subLevelId == null ? 3 : 6) && previous.getAllKeys().equals(dirty.getAllKeys()),
            "Incomplete station comparison");
        for (String name : previous.getAllKeys())
            check(!previous.get(name).equals(dirty.get(name)), "No dirty state for " + name);
        writeDurably(unsaved, Path.of("faults-uncommitted-" + PHASE + ".nbt"));
        CreateFaults.LOGGER.info("FAULTS_STATIONS_DIRTY phase={} stations={}", PHASE, previous.size());
    }
    private static void armCrash(MinecraftServer server, AbstractContraptionEntity entity) throws Exception {
        var committed = capture();
        // Two complete saves at the same tick make level.dat_old a coherent metadata fallback.
        // Flush Sable's storage explicitly before handing control to the process terminator.
        for (int pass = 0; pass < 2; pass++) {
            check(server.saveEverything(false, true, true), "Checkpoint save failed");
            if (subLevelId != null) {
                var map = call(container(), type("api.sublevel.ServerSubLevelContainer"), "getHoldingChunkMap", type("sublevel.storage.holding.SubLevelHoldingChunkMap"), new Class<?>[0]);
                var storage = call(map, type("sublevel.storage.holding.SubLevelHoldingChunkMap"), "getStorage", type("sublevel.storage.serialization.SubLevelStorage"), new Class<?>[0]);
                call(storage, type("sublevel.storage.serialization.SubLevelStorage"), "flush", void.class, new Class<?>[0]);
            }
        }
        writeDurably(committed, MANIFEST);
        for (var pos : blocks.values()) changeUncommitted(fault(level, pos));
        for (var pos : PARTS) changeUncommitted(ContraptionWear.of(entity).get(pos));
        ContraptionWear.of(entity).flush();
        StationRecovery.changeUncommitted(level);
        recordDirty(committed);
        for (var world : server.getAllLevels()) world.noSave = true;
        var token = UUID.randomUUID().toString();
        var ready = new com.google.gson.JsonObject();
        ready.addProperty("phase", PHASE);
        ready.addProperty("pid", ProcessHandle.current().pid());
        ready.addProperty("startedAt", ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli());
        ready.addProperty("token", token);
        ready.addProperty("gameTime", level.getGameTime());
        var readyPath = Path.of("faults-crash-ready-" + PHASE + ".json");
        var temp = readyPath.resolveSibling(readyPath.getFileName() + ".tmp");
        Files.writeString(temp, ready.toString());
        try (var file = FileChannel.open(temp, StandardOpenOption.WRITE)) { file.force(true); }
        Files.move(temp, readyPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        CreateFaults.LOGGER.info("FAULTS_CRASH_ARMED phase={} pid={} clock={} committedGrace={}", PHASE, ProcessHandle.current().pid(), level.getGameTime(), committed.getCompound("native_2").getInt("grace"));
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(3);
        var request = Path.of(PHASE + "-halt.request");
        // Freeze between ticks so the reference save and the deliberately different dirty state stay distinguishable.
        while (System.nanoTime() < deadline) {
            if (!PHASE.equals("arm_force") && Files.exists(request) && Files.readString(request).trim().equals(token)) {
                CreateFaults.LOGGER.info("FAULTS_ABRUPT_HALT phase={} exit=86", PHASE);
                Runtime.getRuntime().halt(86); // No finally blocks, world save or JVM shutdown hooks.
            }
            java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
        }
        throw new AssertionError("Crash controller did not terminate the armed test JVM");
    }
    private static void fail(MinecraftServer server, Throwable failure) {
        failed = true;
        CreateFaults.LOGGER.error("FAULTS_PERSISTENCE_FAILED phase=" + PHASE, failure);
        if (server != null) server.halt(false);
    }

    private static Class<?> type(String name) throws ClassNotFoundException { return Class.forName("dev.ryanhcode.sable." + name); }
    private static Object call(Object receiver, Class<?> owner, String name, Class<?> result, Class<?>[] params, Object... args) {
        try {
            var signature = MethodType.methodType(result, params);
            var lookup = MethodHandles.publicLookup();
            return (receiver == null ? lookup.findStatic(owner, name, signature) : lookup.findVirtual(owner, name, signature).bindTo(receiver)).invokeWithArguments(args);
        } catch (Throwable failure) { throw new AssertionError(name, failure); }
    }
    private static Object container() throws ReflectiveOperationException {
        return call(null, type("api.sublevel.SubLevelContainer"), "getContainer", type("api.sublevel.ServerSubLevelContainer"), new Class<?>[]{ServerLevel.class}, level);
    }
    private static Object sableBody(UUID id) throws ReflectiveOperationException {
        return call(container(), type("api.sublevel.SubLevelContainer"), "getSubLevel", type("sublevel.SubLevel"), new Class<?>[]{UUID.class}, id);
    }
    private static void assembleSable() throws ReflectiveOperationException {
        var origin = BASE.east(48);
        force(origin);
        var positions = List.of(origin, origin.above(), origin.above(2));
        var names = List.of("create:mechanical_press", "aeronautics:andesite_propeller", "aeronautics:steam_vent");
        for (int i = 0; i < 3; i++) {
            var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(names.get(i)));
            check(block != Blocks.AIR, "Unknown fixture block " + names.get(i));
            level.setBlockAndUpdate(positions.get(i), block.defaultBlockState());
            fault(level, positions.get(i));
        }
        Object bounds = type("companion.math.BoundingBox3i").getConstructor(int.class, int.class, int.class, int.class, int.class, int.class)
            .newInstance(origin.getX(), origin.getY(), origin.getZ(), origin.getX(), origin.getY() + 2, origin.getZ());
        Object body = call(null, type("api.SubLevelAssemblyHelper"), "assembleBlocks", type("sublevel.ServerSubLevel"),
            new Class<?>[]{ServerLevel.class, BlockPos.class, Iterable.class, type("companion.math.BoundingBox3ic")}, level, origin, positions, bounds);
        subLevelId = (UUID) call(body, type("sublevel.SubLevel"), "getUniqueId", UUID.class, new Class<?>[0]);
        var plot = call(body, type("sublevel.SubLevel"), "getPlot", type("sublevel.plot.LevelPlot"), new Class<?>[0]);
        var center = (BlockPos) call(plot, type("sublevel.plot.LevelPlot"), "getCenterBlock", BlockPos.class, new Class<?>[0]);
        Object ticket = type("api.sublevel.ticket.SubLevelLoadingTicketType").getField("COMMAND_FORCED").get(null);
        call(container(), type("api.sublevel.ServerSubLevelContainer"), "addForceLoadTicket", boolean.class,
            new Class<?>[]{type("sublevel.ServerSubLevel"), type("api.sublevel.ticket.SubLevelLoadingTicketType"), Object.class}, body, ticket, Unit.INSTANCE);
        for (int i = 0; i < 3; i++) blocks.put("sable_" + i, center.above(i));
        if (!PHASE.startsWith("preset_")) StationRecovery.seed(level, center, true);
        if (!PHASE.startsWith("preset_")) WorkshopRecovery.seed(level, center, true);
    }
}
