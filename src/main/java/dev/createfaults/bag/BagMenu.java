package dev.createfaults.bag;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** The only source of truth is the original held stack. Display rows never exist as takeable slots. */
public final class BagMenu extends AbstractContainerMenu {
    static final int AUTO = 0, UNLOAD = 1, STORE = 2, FIRST = 3, ONE = 0, STACK = 1, LOCK = 2;
    private final Inventory inventory;
    private final int heldSlot;
    private final ItemStack original;

    public BagMenu(int id, Inventory inventory, RegistryFriendlyByteBuf extra) {
        this(id, inventory, extra.readVarInt());
    }

    public BagMenu(int id, Inventory inventory, int slot) {
        super(Bags.MENU.get(), id);
        this.inventory = inventory;
        heldSlot = slot;
        original = bag();
        // Synchronize all destinations through the normal menu protocol, even while the inventory is hidden.
        for (int i = -1; i < inventory.items.size(); i++) {
            addSlot(new Slot(inventory, i < 0 ? Inventory.SLOT_OFFHAND : i, 0, 0) {
                @Override public boolean isActive() { return false; }
                @Override public boolean mayPickup(Player player) { return false; }
                @Override public boolean mayPlace(ItemStack stack) { return false; }
            });
        }
    }

    public ItemStack bag() { return inventory.getItem(heldSlot); }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {}
    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override public boolean stillValid(Player player) {
        return inventory.player == player && player.isAlive() && !player.isSpectator() && Bags.isBag(bag())
            && (player.level().isClientSide() || bag() == original);
    }

    /** Bind the row index to the synchronized menu state. A late double click must not take the next batch. */
    public int command(int op) { return getStateId() << 8 | op; }
    public int rowCommand(int index, int action) { return command(FIRST + index * 3 + action); }

    @Override public boolean clickMenuButton(Player player, int code) {
        if (player.level().isClientSide() || !stillValid(player) || code >>> 8 != getStateId()) return false;
        int op = code & 255;
        var bag = bag();
        if (op == AUTO) Bags.setAutomatic(bag, !Bags.automatic(bag));
        else if (op == UNLOAD) Bags.unload(bag, inventory, -1, Integer.MAX_VALUE);
        else if (op == STORE) {
            for (int i = 0; i < inventory.items.size(); i++) {
                var stack = inventory.items.get(i);
                if (stack.isEmpty() || stack == bag) continue;
                var rest = Bags.insert(bag, stack, false);
                if (rest.getCount() < stack.getCount()) inventory.setItem(i, rest);
            }
        } else {
            int index = (op - FIRST) / 3, action = (op - FIRST) % 3;
            if (index >= Bags.batchCount(bag)) return false;
            if (action == LOCK) Bags.setLocked(bag, index, !Bags.lots(bag).get(index).locked());
            else {
                var stack = Bags.extract(bag, index, Integer.MAX_VALUE, true);
                if (stack.isEmpty()) return false;
                Bags.unload(bag, inventory, index, action == ONE ? 1 : stack.getCount());
            }
        }
        inventory.setChanged();
        broadcastChanges();
        return true;
    }
}
