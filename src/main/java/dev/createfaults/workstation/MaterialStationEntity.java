package dev.createfaults.workstation;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.BlendComposition;
import dev.createfaults.precision.Precision;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemStackHandler;
import java.util.List;

/** Each port is a batch lane. Only finished material is exposed for automated extraction. */
public class MaterialStationEntity extends KineticBlockEntity {
    private final int lanes;
    private final ItemStackHandler storage;
    private final int[] lastCounts;
    private final Ports ports = new Ports(false);
    private final IItemHandlerModifiable menu = new MenuPorts();
    private int setting;
    private boolean redstoneControl;
    private int activeSetting;
    private StationBatch batch;
    // A split grade may need a third stack, even when both feed lots have distinct components.
    private ItemStack queued = ItemStack.EMPTY;
    private int queuedSlot;
    private float progress;
    private boolean outputBlocked;

    public MaterialStationEntity(BlockPos pos, BlockState state) {
        super(Workstations.STATION.get(), pos, state);
        lanes = ((MaterialStationBlock) state.getBlock()).blend ? 2 : 1;
        storage = new ItemStackHandler(2 * lanes);
        lastCounts = new int[storage.getSlots()];
        setting = defaultSetting();
        selectBatch(setting);
    }

    public IItemHandler inventory() { return ports; }
    public IItemHandlerModifiable menuInventory() { return menu; }
    public boolean blender() { return lanes == 2; }
    public int setting() { return setting; }
    public boolean redstoneControl() { return redstoneControl; }
    public int signal() { return level == null || isVirtual() ? 0 : level.getBestNeighborSignal(worldPosition); }
    private int defaultSetting() { return blender() ? 5 : 100; }
    private int maxSetting() { return blender() ? 9 : 100; }

    public int effectiveSetting() {
        if (!redstoneControl) return setting;
        return level == null ? activeSetting : StationBatch.applySignal(setting, signal(), maxSetting());
    }

    public void setSetting(int value) {
        int bounded = Math.clamp(value, 1, maxSetting());
        if (bounded == setting) return;
        setting = bounded;
        selectBatch(effectiveSetting());
        changed();
    }

    public void setRedstoneControl(boolean enabled) {
        if (enabled == redstoneControl) return;
        redstoneControl = enabled;
        selectBatch(effectiveSetting());
        changed();
    }

    private void selectBatch(int effective) {
        boolean charge = blender() && BlendComposition.charge(stack(0), stack(1));
        if (batch != null && activeSetting == effective && charge == (batch == StationBatch.CHARGE)) return;
        activeSetting = effective;
        batch = charge ? StationBatch.CHARGE : blender() ? StationBatch.blend(effective) : StationBatch.REFINE;
        progress = 0;
        outputBlocked = false;
    }

    public float progress() { return progress; }
    public int progressPercent() { return (int) (100 * progress / workRequired()); }
    static int step(int precision) { return precision >= 80 ? 20 : precision >= 50 ? 15 : 10; }
    private float workRequired() { return blender() ? 1280f * batch.total() : 3840f; }
    private ItemStack stack(int slot) { return storage.getStackInSlot(slot); }

    /** Preview the lower grade even before a complete batch is available. */
    public int targetPurity() {
        if (stack(0).isEmpty() || blender() && stack(1).isEmpty()) return -1;
        int effective = effectiveSetting();
        int left = MaterialPurity.get(stack(0));
        if (blender()) {
            if (BlendComposition.charge(stack(0), stack(1))) return 85;
            if (BlendComposition.powder(stack(1))) {
                int diluted = left * effective / 10;
                return diluted < 1 ? -1 : diluted;
            }
            return StationBatch.blend(effective).average(left, MaterialPurity.get(stack(1)));
        }
        return left >= effective ? -1 : Math.min(effective, left + step(Precision.of(this)));
    }

    boolean feed(ItemStack stack) {
        for (int i = 0; i < lanes; i++)
            if (ports.insertItem(i, stack.copyWithCount(1), false, true).isEmpty()) return true;
        return false;
    }

    public ItemStack take() {
        // Recover either finished batch first, then the most recently filled input.
        for (int i = storage.getSlots() - 1; i >= 0; i--) {
            if (i < lanes && !queued.isEmpty()) {
                var taken = queued;
                queued = ItemStack.EMPTY;
                changed();
                return taken;
            }
            if (stack(i).isEmpty()) continue;
            return menu.extractItem(i, stack(i).getCount(), false);
        }
        return ItemStack.EMPTY;
    }

    private void changed() {
        changed(true);
    }

    private void changed(boolean immediate) {
        if (blender()) selectBatch(activeSetting);
        rememberCounts();
        outputBlocked = false;
        setChanged();
        if (level == null || level.isClientSide) return;
        // The staggered fault update already includes the entire station every 20 ticks.
        if (!immediate) {
            var fault = getBehaviour(FaultBehaviour.TYPE);
            if (fault != null && fault.periodicSyncActive()) return;
        }
        sendData();
    }

    private void rememberCounts() {
        for (int i = 0; i < lastCounts.length; i++) lastCounts[i] = stack(i).getCount();
    }

    private boolean validInput(int slot, ItemStack input) {
        if (slot < 0 || slot >= lanes || input.isEmpty()) return false;
        if (!blender()) return MaterialPurity.supports(input) && MaterialPurity.get(input) < effectiveSetting();
        return slot == 0 ? BlendComposition.compatible(input, stack(1))
            : BlendComposition.compatible(stack(0), input);
    }

    @Override public void tick() {
        super.tick();
        if (level == null || level.isClientSide || isVirtual() || isRemoved()) return;
        int effective = effectiveSetting();
        if (activeSetting != effective) {
            selectBatch(effective);
            changed();
        }
        // Refill outside menu transactions: a slot can be cleared again by vanilla after remove().
        if (!queued.isEmpty()) {
            if (!stack(queuedSlot).isEmpty()) return;
            storage.setStackInSlot(queuedSlot, queued);
            queued = ItemStack.EMPTY;
            changed(false);
        }
        if (outputBlocked || stack(0).getCount() < batch.left()
            || blender() && stack(1).getCount() < batch.right()) return;
        if (!blender() && MaterialPurity.get(stack(0)) >= activeSetting) return;
        if (blender() && BlendComposition.powder(stack(1)) && targetPurity() < 1) return;
        float speed = Math.abs(getSpeed());
        if (speed <= 0 || !Float.isFinite(speed)) return;
        // At 64 effective RPM a refining pass takes 60 ticks. Mixing costs 20 ticks per item.
        if (progress < workRequired()) {
            progress = Math.min(workRequired(), progress + speed * (float) Precision.speed(this));
            setChanged();
            if (progress < workRequired()) return;
        }
        for (int i = 0; i < lanes; i++) if (!validInput(i, stack(i))) return;
        int grade = targetPurity();
        if (grade < 0) return;
        var products = StationProducts.preview(stack(0), blender() ? stack(1) : ItemStack.EMPTY, batch, grade);
        if (products.left().isEmpty() || !storage.insertItem(lanes, products.left(), true).isEmpty()
            || !products.right().isEmpty() && !storage.insertItem(3, products.right(), true).isEmpty()) {
            outputBlocked = true;
            return;
        }
        // All outputs fit. No changes while simulating, when stalled or when only one side would fit.
        storage.extractItem(0, batch.left(), false);
        if (blender()) storage.extractItem(1, batch.right(), false);
        storage.insertItem(lanes, products.left(), false);
        if (!products.right().isEmpty()) storage.insertItem(3, products.right(), false);
        queued = products.overflow();
        queuedSlot = products.overflowSlot();
        progress = 0;
        changed(false);
    }

    // Vanilla constructs one update packet and broadcasts that same packet to all tracking players.
    // Only optimize the packet, never the saved, portable, or initial chunk tag.
    @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
        if (level == null || level.isClientSide || isVirtual() || isRemoved()
            || getClass() != MaterialStationEntity.class) return super.getUpdatePacket();
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this,
            (entity, access) -> StationUpdateTag.wrap(entity.getUpdateTag(access)));
    }

    @Override protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        for (int i = 0; i < storage.getSlots(); i++)
            tag.put("MaterialSlot" + i, stack(i).saveOptional(registries));
        tag.putFloat("MaterialProgress", progress);
        tag.putInt("MaterialSetting", setting);
        tag.putInt("MaterialActiveSetting", activeSetting);
        tag.putBoolean("MaterialRedstone", redstoneControl);
        if (blender()) {
            tag.put("MaterialSlot4", queued.saveOptional(registries));
            // Empty overflow has no destination. Always serialize it identically before and after reload.
            tag.putInt("MaterialQueuedSlot", queued.isEmpty() ? 0 : queuedSlot);
        }
    }

    @Override protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        outputBlocked = false;
        setting = tag.contains("MaterialSetting", Tag.TAG_INT)
            ? Math.clamp(tag.getInt("MaterialSetting"), 1, maxSetting()) : defaultSetting();
        redstoneControl = tag.getBoolean("MaterialRedstone");
        selectBatch(redstoneControl && tag.contains("MaterialActiveSetting", Tag.TAG_INT)
            ? Math.clamp(tag.getInt("MaterialActiveSetting"), 1, maxSetting()) : setting);
        for (int i = 0; i < storage.getSlots(); i++)
            storage.setStackInSlot(i, ItemStack.parseOptional(registries, tag.getCompound("MaterialSlot" + i)));
        selectBatch(activeSetting);
        rememberCounts();
        if (blender()) {
            queued = ItemStack.parseOptional(registries, tag.getCompound("MaterialSlot4"));
            queuedSlot = queued.isEmpty() ? 0 : Math.clamp(tag.getInt("MaterialQueuedSlot"), 2, 3);
        }
        float saved = tag.getFloat("MaterialProgress");
        progress = Float.isFinite(saved) ? Math.clamp(saved, 0, workRequired()) : 0;
    }

    @Override public void destroy() {
        super.destroy();
        if (level == null || level.isClientSide || isVirtual()) return;
        for (int i = 0; i < storage.getSlots(); i++)
            if (!stack(i).isEmpty()) Block.popResource(level, worldPosition, storage.extractItem(i, stack(i).getCount(), false));
        if (!queued.isEmpty()) {
            Block.popResource(level, worldPosition, queued);
            queued = ItemStack.EMPTY;
        }
    }

    /** A native contraption keeps these restricted ports in the block NBT, outside its mounted inventory. */
    public static void dropPortableContents(Level level, Vec3 at, CompoundTag saved) {
        if (saved == null || level.isClientSide) return;
        for (int slot = 0; slot < 5; slot++) {
            var item = ItemStack.parseOptional(level.registryAccess(), saved.getCompound("MaterialSlot" + slot));
            if (!item.isEmpty()) level.addFreshEntity(new ItemEntity(level, at.x, at.y, at.z, item));
        }
    }

    @Override public boolean addToGoggleTooltip(List<Component> lines, boolean sneaking) {
        super.addToGoggleTooltip(lines, sneaking);
        lines.add(Component.translatable("create_faults.station.progress", progressPercent())
            .withStyle(ChatFormatting.AQUA));
        for (int i = 0; i < storage.getSlots(); i++) {
            var item = stack(i);
            if (!item.isEmpty()) lines.add(Component.translatable(i < lanes ?
                "create_faults.station.input" : "create_faults.station.output",
                item.getHoverName(), item.getCount(), item.is(dev.createfaults.CreateFaults.CHARGE.get()) ? 85 : MaterialPurity.get(item))
                .withStyle(ChatFormatting.GRAY));
        }
        if (!queued.isEmpty()) lines.add(Component.translatable("create_faults.station.queued",
            queued.getHoverName(), queued.getCount(), MaterialPurity.get(queued)).withStyle(ChatFormatting.GRAY));
        return true;
    }

    /** Vanilla merge edits the count in place. Rejected clicks also notify Slot.setChanged(). */
    public void menuSlotChanged(int slot) {
        if (stack(slot).getCount() == lastCounts[slot]) return;
        if (slot < lanes) progress = 0;
        changed();
    }

    private class Ports implements IItemHandler {
        private final boolean manual;
        private Ports(boolean manual) { this.manual = manual; }

        @Override public int getSlots() { return storage.getSlots(); }
        @Override public ItemStack getStackInSlot(int slot) { return stack(slot); }
        @Override public int getSlotLimit(int slot) { return storage.getSlotLimit(slot); }
        @Override public boolean isItemValid(int slot, ItemStack item) { return validInput(slot, item); }

        @Override public ItemStack insertItem(int slot, ItemStack item, boolean simulate) {
            return insertItem(slot, item, simulate, manual);
        }

        private ItemStack insertItem(int slot, ItemStack item, boolean simulate, boolean immediate) {
            if (!validInput(slot, item)) return item;
            int original = item.getCount();
            var left = storage.insertItem(slot, item, simulate);
            if (!simulate && original != left.getCount()) {
                if (manual) progress = 0;
                changed(immediate);
            }
            return left;
        }

        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (!manual && slot < lanes || amount <= 0) return ItemStack.EMPTY;
            var taken = storage.extractItem(slot, amount, simulate);
            if (!simulate && !taken.isEmpty()) {
                if (slot < lanes) progress = 0;
                changed(manual);
            }
            return taken;
        }
    }

    private final class MenuPorts extends Ports implements IItemHandlerModifiable {
        private MenuPorts() { super(true); }

        @Override public void setStackInSlot(int slot, ItemStack item) {
            var old = stack(slot);
            if (ItemStack.matches(old, item)) {
                menuSlotChanged(slot);
                return;
            }
            boolean removing = item.isEmpty() || item.getCount() <= old.getCount()
                && ItemStack.isSameItemSameComponents(old, item);
            if (!removing && (!validInput(slot, item) || item.getCount() > item.getMaxStackSize())) return;
            storage.setStackInSlot(slot, item);
            if (slot < lanes) progress = 0;
            changed();
        }
    }
}
