package dev.createfaults.logistics;

import dev.createfaults.CreateFaults;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.*;

import java.util.List;
import java.util.function.Supplier;

/** One removable bag. The only inventory accessible to machines is its contents. */
public final class SortingDepot extends Block implements EntityBlock {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CreateFaults.ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CreateFaults.ID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CreateFaults.ID);
    public static final DeferredBlock<SortingDepot> BLOCK = BLOCKS.register("sorting_depot", () ->
        new SortingDepot(Properties.of().strength(3, 5).requiresCorrectToolForDrops().sound(SoundType.COPPER)));
    public static final DeferredItem<BlockItem> ITEM = ITEMS.registerSimpleBlockItem(BLOCK);
    public static final Supplier<BlockEntityType<DepotEntity>> TYPE = TYPES.register("sorting_depot", () ->
        BlockEntityType.Builder.of(DepotEntity::new, BLOCK.get()).build(null));

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TYPES.register(bus);
        bus.addListener((RegisterCapabilitiesEvent e) -> e.registerBlockEntity(Capabilities.ItemHandler.BLOCK,
            TYPE.get(), (entity, side) -> entity.ports()));
    }

    private SortingDepot(Properties properties) { super(properties); }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new DepotEntity(pos, state); }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide || type != TYPE.get() ? null : (world, pos, block, entity) -> {
            if (((world.getGameTime() + pos.asLong() + pos.getX() + 3L * pos.getZ()) & 7L) == 0)
                ((DepotEntity)entity).collect();
        };
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
            Player player, InteractionHand hand, BlockHitResult hit) {
        if (!player.mayBuild() || !held.isEmpty() && !Bags.isBag(held) && !MaterialPurity.supports(held)
            && !held.is(CreateFaults.CHARGE.get()))
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof DepotEntity depot) {
            if (Bags.isBag(held)) {
                // Transfer the actual bag, including for creative players.
                if (depot.install(held)) player.setItemInHand(hand, ItemStack.EMPTY);
            } else if (held.isEmpty() && player.isShiftKeyDown()) {
                player.setItemInHand(hand, depot.uninstall());
            } else if (held.isEmpty()) depot.cycle();
            else depot.sample(held);
            player.displayClientMessage(depot.status(), true);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState old, Level level, BlockPos pos, BlockState state, boolean moving) {
        if (!level.isClientSide && !moving && !old.is(state.getBlock())
                && level.getBlockEntity(pos) instanceof DepotEntity depot) {
            var bag = depot.uninstall();
            if (!bag.isEmpty()) popResource(level, pos, bag);
        }
        super.onRemove(old, level, pos, state, moving);
    }

    @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }
    @Override protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof DepotEntity depot ? depot.fillSignal() : 0;
    }

    @Override public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("create_faults.depot.hint").withStyle(net.minecraft.ChatFormatting.AQUA));
        lines.add(Component.translatable("create_faults.depot.controls").withStyle(net.minecraft.ChatFormatting.GRAY));
    }
}
