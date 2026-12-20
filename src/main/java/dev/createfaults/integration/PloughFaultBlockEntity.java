package dev.createfaults.integration;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.CreateFaults;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import java.util.List;

/** The native plough has no BE. A small BE makes its wear survive placement, movement and saves. */
public final class PloughFaultBlockEntity extends SmartBlockEntity {
    public PloughFaultBlockEntity(BlockPos pos, BlockState state) { super(CreateFaults.PLOUGH_WEAR.get(), pos, state); }
    @Override public void addBehaviours(List<BlockEntityBehaviour> behaviours) {}
}
