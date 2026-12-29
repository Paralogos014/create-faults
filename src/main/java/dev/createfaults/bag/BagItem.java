package dev.createfaults.bag;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.List;

public final class BagItem extends Item {
    public final int capacity, limit;
    BagItem(Properties properties, int capacity, int limit) {
        super(properties);
        this.capacity = capacity;
        this.limit = limit;
    }

    static Component ui(String key, Object... args) {
        return Component.translatable("create_faults.bag." + key, args);
    }

    @Override public boolean canFitInsideContainerItems(ItemStack stack) { return false; }
    @Override public boolean isBarVisible(ItemStack stack) { return Bags.total(stack) > 0; }
    @Override public int getBarWidth(ItemStack stack) {
        return Math.max(1, Math.round(13f * Math.max((float) Bags.total(stack) / capacity,
            (float) Bags.batchCount(stack) / limit)));
    }
    @Override public int getBarColor(ItemStack stack) {
        return Bags.total(stack) >= capacity || Bags.batchCount(stack) >= limit ? 0xffa55b : 0x65d5bf;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(ui("capacity", Bags.total(stack), capacity, Bags.batchCount(stack), limit).copy()
            .withStyle(ChatFormatting.GOLD));
        lines.add(ui(Bags.automatic(stack) ? "on" : "off").copy().withStyle(ChatFormatting.AQUA));
        if (flag.isAdvanced()) lines.add(ui(Bags.isProduct(stack) ? "product" : "ore").copy().withStyle(ChatFormatting.GRAY));
        lines.add(ui("open").copy().withStyle(ChatFormatting.GRAY));
        lines.add(ui("chest").copy().withStyle(ChatFormatting.GRAY));
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (!Bags.isBag(stack) || player.isSpectator()) return InteractionResultHolder.fail(stack);
        if (player instanceof ServerPlayer server) {
            int slot = hand == InteractionHand.MAIN_HAND ? player.getInventory().selected : Inventory.SLOT_OFFHAND;
            server.openMenu(new SimpleMenuProvider((id, inv, owner) -> new BagMenu(id, inv, slot),
                stack.getHoverName()), buf -> buf.writeVarInt(slot));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    // Restrict this shortcut to a real inventory slot, never a result, ghost or filtered machine slot.
    @Override public boolean overrideOtherStackedOnMe(ItemStack bag, ItemStack carried, Slot slot,
        ClickAction action, Player player, SlotAccess cursor) {
        if (action != ClickAction.SECONDARY || carried.isEmpty() || slot.container != player.getInventory()
                || !slot.allowModification(player) || !Bags.isBag(bag)) return false;
        var copy = bag.copy();
        var rest = Bags.insert(copy, carried, false);
        if (rest.getCount() == carried.getCount() || !cursor.set(rest)) return false;
        slot.set(copy);
        return true;
    }

    private static boolean accessible(Level level, BlockPos pos, Player player) {
        return level.mayInteract(player, pos) && player.canInteractWithBlock(pos, 1)
            && level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity box
            && box.stillValid(player) && box.canOpen(player) && box.getLootTable() == null;
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var player = context.getPlayer();
        if (player == null || !player.isShiftKeyDown() || player.isSpectator()) return InteractionResult.PASS;
        var level = context.getLevel();
        var pos = context.getClickedPos();
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.CHEST) && !state.is(Blocks.TRAPPED_CHEST) && !state.is(Blocks.BARREL))
            return InteractionResult.PASS;
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (!player.mayBuild() || !accessible(level, pos, player)) return InteractionResult.FAIL;
        Container target;
        if (state.getBlock() instanceof ChestBlock chest) {
            if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                && !accessible(level, pos.relative(ChestBlock.getConnectedDirection(state)), player))
                return InteractionResult.FAIL;
            target = ChestBlock.getContainer(chest, state, level, pos, false);
        } else target = (Container) level.getBlockEntity(pos);
        if (target == null) return InteractionResult.FAIL;
        var bag = context.getItemInHand();
        int moved = Bags.unload(bag, target, -1, Integer.MAX_VALUE);
        player.getInventory().setChanged();
        player.displayClientMessage(ui("moved", moved, Bags.total(bag)), true);
        return InteractionResult.CONSUME;
    }
}
