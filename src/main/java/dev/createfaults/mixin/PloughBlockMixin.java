package dev.createfaults.mixin;

import com.simibubi.create.content.contraptions.actors.plough.PloughBlock;
import dev.createfaults.integration.PloughFaultBlockEntity;
import dev.createfaults.CreateFaults;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(PloughBlock.class)
public abstract class PloughBlockMixin implements EntityBlock {
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new PloughFaultBlockEntity(pos, state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return type == CreateFaults.PLOUGH_WEAR.get() ? (world, pos, block, entity) -> ((PloughFaultBlockEntity) entity).tick() : null;
    }
}
