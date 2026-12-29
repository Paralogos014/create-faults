package dev.createfaults.workstation;

import com.simibubi.create.content.kinetics.base.KineticBlock;
import com.simibubi.create.foundation.block.IBE;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.BlendComposition;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.List;

public final class MaterialStationBlock extends KineticBlock implements IBE<MaterialStationEntity> {
    private static final VoxelShape SHAPE = Shapes.or(box(0, 1, 0, 16, 6, 16),
        box(1, 6, 1, 15, 15, 15), box(6, 0, 6, 10, 16, 10));
    final boolean blend;

    MaterialStationBlock(Properties properties, boolean blend) {
        super(properties);
        this.blend = blend;
    }

    @Override public Class<MaterialStationEntity> getBlockEntityClass() { return MaterialStationEntity.class; }
    @Override public BlockEntityType<MaterialStationEntity> getBlockEntityType() { return Workstations.STATION.get(); }
    @Override public Direction.Axis getRotationAxis(BlockState state) { return Direction.Axis.Y; }
    @Override public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction side) {
        return side.getAxis() == Direction.Axis.Y;
    }
    @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
            Player player, InteractionHand hand, BlockHitResult hit) {
        // Leave wrenches, offhand placement and unrelated items to their regular Create/vanilla paths.
        if (!player.mayBuild() || (!stack.isEmpty() && (player.isShiftKeyDown()
                || !MaterialPurity.supports(stack) && !(blend && BlendComposition.powder(stack)))))
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof MaterialStationEntity station) {
            if (stack.isEmpty() && !player.isShiftKeyDown()) {
                player.openMenu(new net.minecraft.world.SimpleMenuProvider(
                    (id,inventory,owner) -> new StationMenu(id,inventory,station),getName()),
                    buffer -> buffer.writeBoolean(blend));
            } else if (stack.isEmpty()) {
                var taken = station.take();
                if (!taken.isEmpty()) player.getInventory().placeItemBackInInventory(taken);
            } else if (station.feed(stack)) {
                if (!player.isCreative()) stack.shrink(1);
            } else {
                player.displayClientMessage(Component.translatable("create_faults.station.full"), true);
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                          List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        var snapshot = MachineItems.snapshot(stack);
        int precision = snapshot.isEmpty() ? 80 : snapshot.getInt("version") == 1 ? 50 : snapshot.getInt("precision");
        if (flag.isAdvanced()) lines.add(Component.translatable("create_faults.station.grade").withStyle(ChatFormatting.GOLD));
        lines.add((blend ? Component.translatable("create_faults.station.blender")
            : Component.translatable("create_faults.station.purifier", MaterialStationEntity.step(precision)))
            .withStyle(ChatFormatting.AQUA));
        lines.add(Component.translatable("create_faults.station.controls").withStyle(ChatFormatting.GRAY));
    }
}
