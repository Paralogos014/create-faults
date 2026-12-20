package dev.createfaults.workstation;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.precision.MaterialPurity;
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
public final class MaterialStationEntity extends KineticBlockEntity {
    private final int lanes;
    private final ItemStackHandler storage;
    private final int[] lastCounts;
    private final IItemHandler ports = new Ports(false);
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
        if (batch != null && activeSetting == effective) return;
        activeSetting = effective;
        batch = blender() ? StationBatch.blend(effective) : StationBatch.REFINE;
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
        if (blender()) return StationBatch.blend(effective).average(left, MaterialPurity.get(stack(1)));
        return left >= effective ? -1 : Math.min(effective, left + step(Precision.of(this)));
    }

    boolean feed(ItemStack stack) {
        for (int i = 0; i < lanes; i++)
            if (ports.insertItem(i, stack.copyWithCount(1), false).isEmpty()) return true;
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
        rememberCounts();
        outputBlocked = false;
        setChanged();
        if (level != null && !level.isClientSide) sendData();
    }

    private void rememberCounts() {
        for (int i = 0; i < lastCounts.length; i++) lastCounts[i] = stack(i).getCount();
    }

    private boolean validInput(int slot, ItemStack input) {
        if (slot < 0 || slot >= lanes || input.isEmpty() || !MaterialPurity.supports(input)) return false;
        if (!blender()) return MaterialPurity.get(input) < effectiveSetting();
        var other = stack(1 - slot);
        return other.isEmpty() || (ItemStack.isSameItem(input, other)
            && MaterialPurity.get(input) != MaterialPurity.get(other));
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
            changed();
        }
        if (outputBlocked || stack(0).getCount() < batch.left()
            || blender() && stack(1).getCount() < batch.right()) return;
        if (!blender() && MaterialPurity.get(stack(0)) >= activeSetting) return;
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
        int extra = blender() ? batch.remainder(MaterialPurity.get(stack(0)), MaterialPurity.get(stack(1))) : 0;
        // Allocate the extra points to the right lot first. At most one lot straddles the boundary.
        ItemStack[] products = new ItemStack[lanes];
        ItemStack split = ItemStack.EMPTY;
        int splitSlot = 0;
        for (int i = lanes - 1; i >= 0; i--) {
            int count = i == 0 ? batch.left() : batch.right();
            int high = Math.min(extra, count);
            extra -= high;
            if (high > 0 && high < count) {
                split = MaterialPurity.set(stack(i).copyWithCount(high), grade + 1);
                splitSlot = lanes + i;
            }
            products[i] = high == count ? MaterialPurity.set(stack(i).copyWithCount(count), grade + 1)
                : MaterialPurity.set(stack(i).copyWithCount(count - high), grade);
            if (!storage.insertItem(lanes + i, products[i], true).isEmpty()) {
                outputBlocked = true;
                return;
            }
        }
        // All outputs fit. No changes while simulating, when stalled or when only one side would fit.
        for (int i = 0; i < lanes; i++) {
            storage.extractItem(i, i == 0 ? batch.left() : batch.right(), false);
            storage.insertItem(lanes + i, products[i], false);
        }
        queued = split;
        queuedSlot = splitSlot;
        progress = 0;
        changed();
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
                item.getHoverName(), item.getCount(), MaterialPurity.get(item)).withStyle(ChatFormatting.GRAY));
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
            if (!validInput(slot, item)) return item;
            int original = item.getCount();
            var left = storage.insertItem(slot, item, simulate);
            if (!simulate && original != left.getCount()) {
                if (manual) progress = 0;
                changed();
            }
            return left;
        }

        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (!manual && slot < lanes || amount <= 0) return ItemStack.EMPTY;
            var taken = storage.extractItem(slot, amount, simulate);
            if (!simulate && !taken.isEmpty()) {
                if (slot < lanes) progress = 0;
                changed();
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
