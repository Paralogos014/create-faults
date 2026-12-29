package dev.createfaults.integration;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.FaultApi;
import dev.createfaults.api.MachineAdapter;
import dev.createfaults.core.MachineState;
import dev.createfaults.core.PrecisionRules;
import dev.createfaults.precision.Precision;
import dev.createfaults.precision.StockEffects;
import dev.createfaults.core.WearEngine;
import dev.createfaults.core.WearPolicy;
import dev.createfaults.core.WorkClock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.data.FaultProfiles;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32C;

public final class FaultBehaviour extends BlockEntityBehaviour {
    public static final BehaviourType<FaultBehaviour> TYPE = new BehaviourType<>();
    public static final String KEY = "CreateFaults";
    public static final String QUALITY = "CreateFaultsQuality";
    private MachineState state;
    private volatile int precision = PrecisionRules.STANDARD;
    private int snapshotVersion = 2;
    private StockEffects stock = StockEffects.NONE;
    private WearPolicy policy = WearPolicy.DEFAULT;
    private ResourceLocation material;
    private ResourceLocation process;
    private ResourceLocation scrap = ResourceLocation.withDefaultNamespace("iron_nugget");
    private int scrapCount = 4;
    private int syncTicks;
    private boolean portableProxy;
    private byte[] syncTemplate;
    private boolean scrapping;
    private CompoundTag quarantinedData;
    private volatile double publishedEfficiency = 1;
    private boolean connectionBlocked;
    private final WorkClock workClock = new WorkClock();

    public FaultBehaviour(SmartBlockEntity blockEntity) {
        super(blockEntity);
        // Machines placed or loaded together used to send every block update on one tick.
        // Spread the first refresh over the next second. Transitions still bypass the timer.
        syncTicks = Math.floorMod(net.minecraft.util.Mth.murmurHash3Mixer(blockEntity.getBlockPos().hashCode()), 20);
    }
    @Override public BehaviourType<?> getType() { return TYPE; }
    // Safe NBT is used by schematics too: preserve wear instead of manufacturing free new machines.
    @Override public boolean isSafeNBT() { return true; }
    public MachineState state() { return state; }
    public int precision() { return precision; }
    public double efficiency() { return publishedEfficiency; }
    /** An automation update can rely on the regular server refresh only while this behaviour ticks. */
    public boolean periodicSyncActive() {
        return state != null && !state.destroyed() && quarantinedData == null && !portableProxy
            && getWorld() != null && !getWorld().isClientSide && !blockEntity.isVirtual() && !blockEntity.isRemoved()
            && FaultApi.owner(blockEntity) == blockEntity && FaultApi.findAdapter(blockEntity) != null;
    }
    public boolean allowWorkTick() {
        return getWorld() == null || blockEntity.isVirtual()
            || workClock.advance(getWorld().getGameTime(), efficiency());
    }
    private void publishEfficiency() { publishedEfficiency = state == null ? 1 : state.efficiency(policy); }
    private void updateConnection() {
        boolean blocked = efficiency() == 0;
        if (blocked != connectionBlocked && blockEntity instanceof KineticBlockEntity kinetic) {
            connectionBlocked = blocked;
            KineticFaultController.changeConnection(kinetic, blocked);
        }
    }

    public boolean ensureState() {
        if (FaultApi.owner(blockEntity) != blockEntity) return false;
        if (state != null) return true;
        if (getWorld() == null || getWorld().isClientSide || blockEntity.isVirtual()
            || FaultApi.findAdapter(blockEntity) == null || !FaultProfiles.machine(blockEntity.getBlockState().getBlock()).enabled())
            return false;
        initializeState();
        blockEntity.setChanged();
        blockEntity.sendData();
        return true;
    }

    /** A detached representation of a native contraption block has no world ticker or kinetic network. */
    public boolean initializePortable() {
        portableProxy = true;
        return initializeState();
    }

    private boolean initializeState() {
        if (state != null) return true;
        if (FaultApi.findAdapter(blockEntity) == null || !FaultProfiles.machine(blockEntity.getBlockState().getBlock()).enabled()) return false;
        FaultProfiles.Resolved resolved;
        try {
            resolved = FaultProfiles.resolve(blockEntity.getBlockState().getBlock(), material, process);
        } catch (IllegalArgumentException ex) {
            CreateFaults.LOGGER.warn("Unknown manufacturing quality at {}; using block profile", getPos());
            resolved = FaultProfiles.resolve(blockEntity.getBlockState().getBlock(), null, null);
        }
        precision = Precision.reference(blockEntity.getBlockState().getBlock());
        state = new MachineState(Math.clamp(resolved.maximum()*PrecisionRules.lifetime(precision),1,1e12),
            Math.clamp(resolved.robustness()*PrecisionRules.robustness(precision),.01,1e6));
        material = resolved.material();
        process = resolved.process();
        policy = resolved.policy();
        scrap = resolved.scrap();
        scrapCount = resolved.scrapCount();
        publishEfficiency();
        return true;
    }

    public void tickPortable(boolean working, double units) {
        if (state == null || quarantinedData != null) return;
        WearEngine.tick(state, policy, working, units, getWorld().random::nextDouble);
        publishEfficiency();
    }

    public boolean repairPortable() {
        if (state == null || quarantinedData != null || !state.repair(policy)) return false;
        publishEfficiency();
        return true;
    }

    public CompoundTag snapshot() { return state == null ? new CompoundTag() : writeState(); }

    /** Only an absent key means no previous lifetime. Empty or wrongly typed saved data stays explicit. */
    public static CompoundTag savedSnapshot(CompoundTag parent) {
        if (!parent.contains(KEY)) return new CompoundTag();
        if (parent.contains(KEY, Tag.TAG_COMPOUND) && !parent.getCompound(KEY).isEmpty()) return parent.getCompound(KEY).copy();
        CompoundTag damaged = new CompoundTag();
        damaged.put("unreadable_original", parent.get(KEY).copy());
        return damaged;
    }

    public static boolean validSnapshot(CompoundTag tag) {
        try {
            requireSnapshotFields(tag);
            new MachineState(tag.getDouble("maximum"), tag.getDouble("durability"), tag.getDouble("robustness"), tag.getBoolean("jammed"), tag.getInt("grace"));
            ResourceLocation.parse(tag.getString("material"));
            ResourceLocation.parse(tag.getString("process"));
            ResourceLocation.parse(tag.getString("scrap"));
            WearPolicy.requireRange(tag.getInt("scrap_count"), 0, 64, "scrap_count");
            var p = tag.getCompound("policy");
            new WearPolicy(p.getDouble("passive"), p.getDouble("working"), p.getDouble("critical"), p.getDouble("efficiency"), p.getDouble("failure_min"), p.getDouble("failure_max"), p.getInt("grace"));
            return true;
        } catch (RuntimeException invalid) { return false; }
    }

    private static void requireFields(CompoundTag tag, int type, String... names) {
        for (String name : names) if (!tag.contains(name, type))
            throw new IllegalArgumentException("Missing or wrongly typed fault field: " + name);
    }

    /** NBT getters return zero for absent/wrongly typed fields; that must not clear faults or grace. */
    private static void requireSnapshotFields(CompoundTag tag) {
        requireFields(tag, Tag.TAG_INT, "version", "grace", "scrap_count");
        var effects = StockEffects.read(tag);
        if (effects.role() != null && (tag.getInt("scrap_count") != 0 || tag.getInt("precision") > effects.fraction()))
            throw new IllegalArgumentException("Inconsistent substitute material");
        if (tag.getInt("version") == 2) {
            requireFields(tag, Tag.TAG_INT, "precision");
            PrecisionRules.check(tag.getInt("precision"));
        } else if (tag.getInt("version") != 1 || tag.contains("precision")) {
            throw new IllegalArgumentException("Unknown or inconsistent fault data version");
        }
        requireFields(tag, Tag.TAG_DOUBLE, "maximum", "durability", "robustness");
        requireFields(tag, Tag.TAG_BYTE, "jammed");
        if (tag.getByte("jammed") != 0 && tag.getByte("jammed") != 1)
            throw new IllegalArgumentException("Invalid saved fault flag");
        requireFields(tag, Tag.TAG_STRING, "material", "process", "scrap");
        requireFields(tag, Tag.TAG_COMPOUND, "policy");
        var p = tag.getCompound("policy");
        requireFields(p, Tag.TAG_DOUBLE, "passive", "working", "critical", "efficiency", "failure_min", "failure_max");
        requireFields(p, Tag.TAG_INT, "grace");
    }

    public void restoreSnapshot(CompoundTag snapshot) {
        CompoundTag parent = new CompoundTag();
        parent.put(KEY, snapshot.copy());
        read(parent, getWorld().registryAccess(), false);
        blockEntity.setChanged();
    }

    @Override
    public void tick() {
        if (getWorld() == null || getWorld().isClientSide || blockEntity.isVirtual() || blockEntity.isRemoved()) return;
        if (!ensureState()) return;
        updateConnection();
        if (quarantinedData != null) return;
        MachineAdapter adapter = FaultApi.findAdapter(blockEntity);
        if (adapter == null) return;
        double previous = efficiency();
        boolean wasJammed = state.jammed();
        var previousCondition = state.condition(policy);
        WearEngine.tick(state, policy, adapter.isWorking(blockEntity), adapter.workUnits(blockEntity), getWorld().random::nextDouble);
        publishEfficiency();
        updateConnection();
        blockEntity.setChanged();
        boolean transition = wasJammed != state.jammed() || previousCondition != state.condition(policy);
        // Notify/sync continuously worn machines at most once a second, faults immediately.
        if (++syncTicks >= 20 || transition) {
            syncTicks = 0;
            adapter.efficiencyChanged(blockEntity, previous, efficiency());
            blockEntity.sendData();
        }
        if (state.destroyed() && !scrapping) {
            scrapping = true;
            CreateFaults.queueScrap(this);
        }
    }

    public boolean repair() {
        if (getWorld() == null || getWorld().isClientSide || !ensureState() || quarantinedData != null) return false;
        double previous = efficiency();
        if (!state.repair(policy)) return false;
        publishEfficiency();
        updateConnection();
        MachineAdapter adapter = FaultApi.findAdapter(blockEntity);
        if (adapter != null) adapter.efficiencyChanged(blockEntity, previous, efficiency());
        blockEntity.setChanged();
        blockEntity.sendData();
        return true;
    }

    /** Defer removal until tickers return to avoid deleting a block entity inside its own ticker. */
    public void finishScrapping() {
        scrapping = false;
        if (getWorld() == null || getWorld().isClientSide || state == null || !state.destroyed()
            || blockEntity.isRemoved() || getWorld().getBlockEntity(getPos()) != blockEntity) return;
        var level = getWorld();
        var pos = getPos();
        // false skips the original block loot; inventory teardown remains the owning mod's responsibility.
        if (level.destroyBlock(pos, false)) {
            for (ItemStack stack : scrapDrops()) Block.popResource(level, pos, stack);
        }
    }

    public List<ItemStack> scrapDrops() {
        if (scrapCount == 0 || !BuiltInRegistries.ITEM.containsKey(scrap)) return List.of();
        return List.of(new ItemStack(BuiltInRegistries.ITEM.get(scrap), scrapCount));
    }

    /** Preserve only our state in the normal machine drop; never copy a machine's inventory or network. */
    public void preserveOnDrop(ItemStack stack) {
        if (!ensureState() || stack.isEmpty()) return;
        CompoundTag blockData = stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag();
        var targetType = stack.getItem() instanceof BlockItem item && item.getBlock() instanceof IBE<?> target
            ? target.getBlockEntityType() : blockEntity.getType();
        blockData.putString("id", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(targetType).toString());
        blockData.put(KEY, writeState());
        stack.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(blockData));
    }

    public void addTooltip(List<Component> tooltip) {
        if (state == null) return;
        tooltip.add(Component.translatable("create_faults.goggles.title").withStyle(ChatFormatting.GOLD));
        if (quarantinedData != null) {
            tooltip.add(Component.translatable("create_faults.status.invalid_data").withStyle(ChatFormatting.RED));
            return;
        }
        tooltip.add(Component.translatable("create_faults.goggles.durability", format(state.durability()), format(state.maximum()))
            .withStyle(state.ratio() > .5 ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        tooltip.add(Component.translatable("create_faults.goggles.robustness", format(state.robustness())).withStyle(ChatFormatting.GRAY));
        Precision.describe(tooltip, blockEntity.getBlockState().getBlock().asItem().getDefaultInstance(), precision);
        stock.describe(tooltip);
        tooltip.add(Component.translatable("create_faults.goggles.efficiency", Math.round(efficiency() * 100)).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(state.jammed() ? "create_faults.status.jammed"
            : "create_faults.status." + state.condition(policy).name().toLowerCase(Locale.ROOT)).withStyle(ChatFormatting.YELLOW));
    }
    private static String format(double value) { return String.format(Locale.ROOT, "%.1f", value); }

    @Override public void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        if (clientPacket && state != null && quarantinedData == null && !portableProxy
            && getWorld() != null && !blockEntity.isVirtual() && !blockEntity.isRemoved()) {
            tag.remove(KEY);
            tag.putByteArray(SYNC, syncBytes());
            return;
        }
        // A moving contraption may reuse an update tag originally captured on the ground.
        if (clientPacket) tag.remove(SYNC);
        if (state != null) tag.put(KEY, writeState());
        else if (material != null || process != null) {
            CompoundTag quality = new CompoundTag();
            if (material != null) quality.putString("material", material.toString());
            if (process != null) quality.putString("process", process.toString());
            tag.put(QUALITY, quality);
        }
    }

    private static final String SYNC = "CreateFaultsSync";
    private static final byte WIRE_VERSION = 1;
    // Big endian. Only the jam flag, remaining grace and durability change between full state reads.
    private static final int DYNAMIC_END = 2 + Integer.BYTES + Double.BYTES;
    private static final int IDS_START = DYNAMIC_END + 4 + 2 * Short.BYTES + Integer.BYTES + 8 * Double.BYTES;

    private byte[] syncBytes() {
        if (syncTemplate == null) {
            // Resource locations cannot contain newlines. Send names, never local registry ordinals.
            byte[] ids = (material + "\n" + process + "\n" + scrap + "\n"
                + (stock.role() == null ? "" : stock.role())).getBytes(StandardCharsets.UTF_8);
            var buf = ByteBuffer.allocate(IDS_START + ids.length + Integer.BYTES);
            buf.position(DYNAMIC_END);
            buf.put((byte)snapshotVersion).put((byte)precision).put((byte)scrapCount).put((byte)stock.fraction())
                .putShort((short)stock.life()).putShort((short)stock.toughness()).putInt(policy.repairGraceTicks())
                .putDouble(state.maximum()).putDouble(state.robustness())
                .putDouble(policy.passivePerSecond()).putDouble(policy.workingPerSecond())
                .putDouble(policy.criticalRatio()).putDouble(policy.minimumEfficiency())
                .putDouble(policy.minFailureRate()).putDouble(policy.maxFailureRate()).put(ids);
            syncTemplate = buf.array();
        }
        // NBT owns the published bytes. Subsequent ticks must not mutate a packet in flight.
        byte[] bytes = syncTemplate.clone();
        ByteBuffer.wrap(bytes).put(WIRE_VERSION).put((byte)(state.jammed() ? 1 : 0))
            .putInt(state.graceTicks()).putDouble(state.durability())
            .putInt(bytes.length - Integer.BYTES, checksum(bytes));
        return bytes;
    }

    private static int checksum(byte[] bytes) {
        var crc = new CRC32C();
        crc.update(bytes, 0, bytes.length - Integer.BYTES);
        return (int)crc.getValue();
    }

    private void readSync(byte[] bytes) {
        var buf = ByteBuffer.wrap(bytes);
        int end = bytes.length - Integer.BYTES;
        if (end <= IDS_START || buf.get() != WIRE_VERSION || buf.getInt(end) != checksum(bytes))
            throw new IllegalArgumentException("Invalid fault sync format or checksum");
        int jam = buf.get();
        int grace = buf.getInt();
        double durability = buf.getDouble();
        int version = buf.get(), grade = buf.get(), count = buf.get(), share = buf.get();
        int life = buf.getShort(), toughness = buf.getShort(), protection = buf.getInt();
        if ((jam != 0 && jam != 1) || (version != 1 && version != 2)
            || (version == 1 && grade != PrecisionRules.STANDARD) || count < 0 || count > 64)
            throw new IllegalArgumentException("Invalid fault sync fields");
        PrecisionRules.check(grade);
        var synced = new MachineState(buf.getDouble(), durability, buf.getDouble(), jam == 1, grace);
        var rates = new WearPolicy(buf.getDouble(), buf.getDouble(), buf.getDouble(),
            buf.getDouble(), buf.getDouble(), buf.getDouble(), protection);
        var ids = new String(bytes, IDS_START, end - IDS_START, StandardCharsets.UTF_8).split("\n", -1);
        if (ids.length != 4) throw new IllegalArgumentException("Invalid fault sync identifiers");
        var effects = new StockEffects(life, toughness, ids[3].isEmpty() ? null : ResourceLocation.parse(ids[3]), share);
        if (effects.role() != null && (life != 0 || toughness != 0 || count != 0 || version == 2 && grade > share))
            throw new IllegalArgumentException("Invalid fault sync substitute");
        material = ResourceLocation.parse(ids[0]);
        process = ResourceLocation.parse(ids[1]);
        scrap = ResourceLocation.parse(ids[2]);
        snapshotVersion = version;
        precision = grade;
        scrapCount = count;
        state = synced;
        policy = rates;
        stock = effects;
    }

    private CompoundTag writeState() {
        if (quarantinedData != null) return quarantinedData.copy();
        CompoundTag tag = new CompoundTag();
        tag.putInt("version", snapshotVersion);
        stock.write(tag);
        if (snapshotVersion == 2) tag.putInt("precision", precision);
        tag.putDouble("maximum", state.maximum());
        tag.putDouble("durability", state.durability());
        tag.putDouble("robustness", state.robustness());
        tag.putBoolean("jammed", state.jammed());
        tag.putInt("grace", state.graceTicks());
        tag.putString("material", material.toString());
        tag.putString("process", process.toString());
        tag.putString("scrap", scrap.toString());
        tag.putInt("scrap_count", scrapCount);
        CompoundTag p = new CompoundTag();
        p.putDouble("passive", policy.passivePerSecond());
        p.putDouble("working", policy.workingPerSecond());
        p.putDouble("critical", policy.criticalRatio());
        p.putDouble("efficiency", policy.minimumEfficiency());
        p.putDouble("failure_min", policy.minFailureRate());
        p.putDouble("failure_max", policy.maxFailureRate());
        p.putInt("grace", policy.repairGraceTicks());
        tag.put("policy", p);
        return tag;
    }

    @Override public void read(CompoundTag parent, HolderLookup.Provider registries, boolean clientPacket) {
        syncTemplate = null;
        boolean compact = clientPacket && parent.contains(SYNC) && !parent.contains(KEY);
        if (!compact && !parent.contains(KEY)) {
            if (parent.contains(QUALITY, Tag.TAG_COMPOUND)) {
                CompoundTag quality = parent.getCompound(QUALITY);
                material = ResourceLocation.tryParse(quality.getString("material"));
                process = ResourceLocation.tryParse(quality.getString("process"));
            }
            return;
        }
        CompoundTag tag = compact ? null : savedSnapshot(parent);
        quarantinedData = null;
        try {
            if (compact) {
                readSync(parent.getByteArray(SYNC));
                publishEfficiency();
                return;
            }
            requireSnapshotFields(tag);
            snapshotVersion = tag.getInt("version");
            stock = StockEffects.read(tag);
            precision = snapshotVersion == 1 ? PrecisionRules.STANDARD : tag.getInt("precision");
            state = new MachineState(tag.getDouble("maximum"), tag.getDouble("durability"), tag.getDouble("robustness"),
                tag.getBoolean("jammed"), tag.getInt("grace"));
            material = ResourceLocation.parse(tag.getString("material"));
            process = ResourceLocation.parse(tag.getString("process"));
            scrap = ResourceLocation.parse(tag.getString("scrap"));
            scrapCount = (int) WearPolicy.requireRange(tag.getInt("scrap_count"), 0, 64, "scrap_count");
            CompoundTag p = tag.getCompound("policy");
            policy = new WearPolicy(p.getDouble("passive"), p.getDouble("working"), p.getDouble("critical"),
                p.getDouble("efficiency"), p.getDouble("failure_min"), p.getDouble("failure_max"), p.getInt("grace"));
        } catch (RuntimeException ex) {
            // Stop safely, preserving unknown data for recovery instead of resetting or deleting the machine.
            if (compact) {
                quarantinedData = new CompoundTag();
                quarantinedData.put(SYNC, parent.get(SYNC).copy());
            } else quarantinedData = tag.copy();
            state = new MachineState(1, .1, 1, true, 200);
            material = FaultProfiles.DEFAULT;
            process = FaultProfiles.DEFAULT;
            policy = WearPolicy.DEFAULT;
            scrap = ResourceLocation.withDefaultNamespace("iron_nugget");
            scrapCount = 0;
            CreateFaults.LOGGER.error("Invalid saved fault data at {}", getPos(), ex);
        }
        publishEfficiency();
    }
}
