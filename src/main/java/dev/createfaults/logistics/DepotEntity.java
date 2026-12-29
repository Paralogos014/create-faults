package dev.createfaults.logistics;

import dev.createfaults.api.Minerals;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import dev.createfaults.precision.MixtureFuel;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import java.util.Locale;

/** Cached outlet only. Simulation and stale capabilities cannot mutate, move or retain the bag. */
public final class DepotEntity extends BlockEntity {
    private enum Filter { ALL, FUEL, ITEM, MINIMUM, MAXIMUM, COMPANION, STEEL, EXACT }
    private Filter mode = Filter.ALL;
    private ItemStack bag = ItemStack.EMPTY, pattern = ItemStack.EMPTY, rejected = ItemStack.EMPTY;
    private int index = -2;
    private final Ports ports = new Ports();

    public DepotEntity(BlockPos pos, BlockState state) { super(SortingDepot.TYPE.get(), pos, state); }
    public IItemHandler ports() { return ports; }
    private boolean active() { return level != null && !level.isClientSide && !isRemoved(); }
    public int fillSignal() {
        int count = Bags.total(bag);
        if (count == 0 || !(bag.getItem() instanceof dev.createfaults.bag.BagItem type)) return 0;
        return 1 + Math.max(count * 14 / type.capacity, Bags.batchCount(bag) * 14 / type.limit);
    }
    private void changed() {
        index = -2;
        rejected = ItemStack.EMPTY;
        setChanged();
    }

    public boolean install(ItemStack offered) {
        if (!active() || !bag.isEmpty() || !Bags.isBag(offered)) return false;
        bag = offered.split(1);
        changed();
        return true;
    }

    public ItemStack uninstall() {
        if (!active()) return ItemStack.EMPTY;
        var old = bag;
        bag = ItemStack.EMPTY;
        changed();
        return old;
    }
    public void sample(ItemStack item) {
        if (!active()) return;
        pattern = item.copyWithCount(1);
        mode = Filter.ITEM;
        changed();
    }
    public void cycle() {
        if (!active()) return;
        var choices = Filter.values();
        do {
            mode = choices[(mode.ordinal() + 1) % choices.length];
        } while ((mode.ordinal() >= Filter.ITEM.ordinal() && pattern.isEmpty())
            || mode == Filter.STEEL && !Metallurgy.isSteel(pattern)
            || mode == Filter.COMPANION && MaterialPurity.impurities(pattern).isEmpty());
        changed();
    }

    public Component status() {
        if (bag.isEmpty()) return Component.translatable("create_faults.depot.empty");
        var description = Component.translatable("create_faults.depot." + mode.name().toLowerCase(Locale.ROOT),
            pattern.getHoverName(), pattern.is(dev.createfaults.CreateFaults.CHARGE.get()) ? 85 : MaterialPurity.get(pattern),
            Metallurgy.grade(pattern).label());
        return Component.translatable("create_faults.depot.status", Bags.total(bag), Bags.batchCount(bag), description);
    }

    private boolean accepts(ItemStack stack) {
        return switch (mode) {
            case ALL -> true;
            case FUEL -> !stack.is(Items.DIAMOND) && !MaterialPurity.impurities(stack).containsKey(Minerals.DIAMOND)
                && !Metallurgy.isSteel(stack) && (stack.is(Items.COAL) && !MaterialPurity.has(stack) || MixtureFuel.ticks(stack) > 0);
            case ITEM -> ItemStack.isSameItem(pattern, stack);
            case MINIMUM -> ItemStack.isSameItem(pattern, stack) && MaterialPurity.get(stack) >= MaterialPurity.get(pattern);
            case MAXIMUM -> ItemStack.isSameItem(pattern, stack) && MaterialPurity.get(stack) <= MaterialPurity.get(pattern);
            case COMPANION -> ItemStack.isSameItem(pattern, stack)
                && MaterialPurity.impurities(pattern).keySet().equals(MaterialPurity.impurities(stack).keySet());
            case STEEL -> ItemStack.isSameItem(pattern, stack) && Metallurgy.grade(stack) == Metallurgy.grade(pattern);
            case EXACT -> ItemStack.isSameItemSameComponents(pattern, stack);
        };
    }

    private int selected() {
        if (index == -2) {
            index = -1;
            for (var lot : Bags.lots(bag)) {
                if (!lot.locked() && accepts(lot.stack())) { index = lot.index(); break; }
            }
        }
        return index;
    }

    // Adjacent vertical blocks share a chunk. Commit one transaction without firing external inventory callbacks.
    void collect() {
        if (!active() || !Bags.isProduct(bag) || Bags.total(bag) >= 512) return;
        if (!(level.getBlockEntity(worldPosition.above()) instanceof AbstractFurnaceBlockEntity furnace)
            || furnace.getClass() != FurnaceBlockEntity.class && furnace.getClass() != BlastFurnaceBlockEntity.class) return;
        var offered = furnace.getItem(2);
        if (offered.isEmpty() || ItemStack.isSameItemSameComponents(rejected, offered)
            || !furnace.canTakeItemThroughFace(2, offered, Direction.DOWN)) return;
        var next = bag.copy();
        var rest = Bags.insert(next, offered, false);
        if (rest.getCount() == offered.getCount()) {
            rejected = offered.copyWithCount(1);
            return;
        }
        furnace.removeItem(2, offered.getCount() - rest.getCount());
        bag = next;
        changed();
        furnace.setChanged();
    }

    private final class Ports implements IItemHandler {
        @Override public int getSlots() { return 2; }
        @Override public int getSlotLimit(int slot) { return 64; }
        @Override public ItemStack getStackInSlot(int slot) { return extractItem(slot, 64, true); }
        @Override public boolean isItemValid(int slot, ItemStack stack) {
            return slot == 0 && active() && Bags.insert(bag, stack, true).getCount() < stack.getCount();
        }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (slot != 0 || stack.isEmpty() || !active()) return stack;
            var rest = Bags.insert(bag, stack, simulate);
            if (!simulate && rest.getCount() != stack.getCount()) changed();
            return rest;
        }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (slot != 1 || !active() || amount <= 0 || selected() < 0) return ItemStack.EMPTY;
            var stack = Bags.extract(bag, index, amount, simulate);
            if (!simulate && !stack.isEmpty()) changed();
            return stack;
        }
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.saveAdditional(tag, lookup);
        tag.put("Bag", bag.saveOptional(lookup));
        tag.put("Pattern", pattern.saveOptional(lookup));
        tag.putString("Mode", mode.name());
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.loadAdditional(tag, lookup);
        bag = ItemStack.parseOptional(lookup, tag.getCompound("Bag"));
        pattern = ItemStack.parseOptional(lookup, tag.getCompound("Pattern"));
        try { mode = Filter.valueOf(tag.getString("Mode")); }
        catch (IllegalArgumentException invalid) { mode = Filter.EXACT; }
        index = -2;
        rejected = ItemStack.EMPTY;
    }
}
