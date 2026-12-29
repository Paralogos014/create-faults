package dev.createfaults.workstation;

import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.BlendComposition;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import java.util.function.IntSupplier;

/** A client keeps a menu-local mirror, never a mutable reference to the level's station. */
public final class StationMenu extends AbstractContainerMenu {
    private final MaterialStationEntity station;
    private final boolean blender;
    private final int inputs;
    private final DataSlot setting, effective, progress, signal, target, redstone;

    public StationMenu(int id, Inventory inventory, RegistryFriendlyByteBuf data) {
        this(id, inventory, null, data.readBoolean());
    }

    public StationMenu(int id, Inventory inventory, MaterialStationEntity station) {
        this(id, inventory, station, station.blender());
    }

    private StationMenu(int id, Inventory inventory, MaterialStationEntity station, boolean blender) {
        super(Workstations.MENU.get(), id);
        this.station = station;
        this.blender = blender;
        inputs = blender ? 2 : 1;
        IItemHandlerModifiable handler = station == null ? new ItemStackHandler(inputs * 2) : station.menuInventory();
        int[] xs = blender ? new int[]{19,55,141,177} : new int[]{37,159};
        for (int i=0; i<xs.length; i++) {
            boolean input = i<inputs;
            int lane = i;
            addSlot(new SlotItemHandler(handler,i,xs[i],61) {
                @Override public boolean mayPlace(ItemStack stack) {
                    if (!input || stack.isEmpty()) return false;
                    if (station != null) return super.mayPlace(stack);
                    if (!blender) return MaterialPurity.supports(stack) && MaterialPurity.get(stack)<effectiveSetting();
                    return lane == 0 ? BlendComposition.compatible(stack, handler.getStackInSlot(1))
                        : BlendComposition.compatible(handler.getStackInSlot(0), stack);
                }
                @Override public void setChanged() {
                    super.setChanged();
                    if (station != null) station.menuSlotChanged(lane);
                }
            });
        }
        for(int row=0;row<3;row++) for(int col=0;col<9;col++)
            addSlot(new Slot(inventory,9+row*9+col,26+18*col,146+18*row));
        for(int col=0;col<9;col++) addSlot(new Slot(inventory,col,26+18*col,204));
        setting = watch(() -> station.setting());
        effective = watch(() -> station.effectiveSetting());
        progress = watch(() -> station.progressPercent());
        signal = watch(() -> station.signal());
        target = watch(() -> station.targetPurity());
        redstone = watch(() -> station.redstoneControl() ? 1 : 0);
    }

    private DataSlot watch(IntSupplier read) {
        return addDataSlot(station==null ? DataSlot.standalone() : new DataSlot() {
            @Override public int get() { return read.getAsInt(); }
            @Override public void set(int value) {}
        });
    }
    public boolean blender() { return blender; }
    public boolean redstoneControl() { return redstone.get()!=0; }
    public int setting() { return setting.get(); }
    public int effectiveSetting() { return effective.get(); }
    public int progressPercent() { return progress.get(); }
    public int signal() { return signal.get(); }
    public int targetPurity() { return target.get(); }

    @Override public boolean stillValid(Player player) {
        if (station==null) return true;
        return !station.isRemoved() && station.getLevel()==player.level() && player.mayBuild()
            && player.level().getBlockEntity(station.getBlockPos())==station
            && player.canInteractWithBlock(station.getBlockPos(),4);
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (station==null || !stillValid(player) || player.isSpectator()) return false;
        switch(id) {
            case 0,1 -> station.setSetting(setting()+(id==0 ? -1 : 1));
            case 2 -> station.setRedstoneControl(!redstoneControl());
            case 3 -> { station.setRedstoneControl(false); station.setSetting(blender ? 5 : 100); }
            case 4,5 -> {
                if (blender) return false;
                station.setSetting(setting()+(id==4 ? -10 : 10));
            }
            default -> { return false; }
        }
        broadcastChanges();
        return true;
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (index<0 || index>=slots.size() || !stillValid(player)) return ItemStack.EMPTY;
        var slot = getSlot(index);
        if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var original = slot.getItem().copy();
        var moved = original.copy();
        boolean machine = index<inputs*2;
        if (!machine && !getSlot(0).mayPlace(original) && (!blender || !getSlot(1).mayPlace(original)))
            return ItemStack.EMPTY;
        if (!moveItemStackTo(moved,machine ? inputs*2 : 0,machine ? slots.size() : inputs,machine))
            return ItemStack.EMPTY;
        slot.setByPlayer(moved.isEmpty() ? ItemStack.EMPTY : moved);
        slot.onTake(player,original.copyWithCount(original.getCount()-moved.getCount()));
        return original;
    }
}
