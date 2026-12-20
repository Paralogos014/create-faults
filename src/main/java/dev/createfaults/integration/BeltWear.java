package dev.createfaults.integration;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.belt.BeltBlock;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import java.util.LinkedHashMap;
import java.util.Map;

/** A rebuilt belt inherits its weakest component. Changing length must never renew service life. */
public final class BeltWear {
    private BeltWear() {}
    public static CompoundTag snapshot(Level level, BlockPos pos) {
        var fault = BlockEntityBehaviour.get(level.getBlockEntity(pos), FaultBehaviour.TYPE);
        return fault != null && fault.ensureState() ? fault.snapshot() : new CompoundTag();
    }
    public static CompoundTag weaker(CompoundTag a, CompoundTag b) {
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        // Unknown data stays quarantined; don't turn malformed data into a new machine.
        if (!FaultBehaviour.validSnapshot(a)) return a;
        if (!FaultBehaviour.validSnapshot(b)) return b;
        CompoundTag result = (a.getDouble("durability") / a.getDouble("maximum") <= b.getDouble("durability") / b.getDouble("maximum") ? a : b).copy();
        result.putBoolean("jammed", a.getBoolean("jammed") || b.getBoolean("jammed"));
        // Protection belongs to the inherited lifetime. A fresh shaft (grace 0) must not
        // erase a repaired belt's remaining protection. Ties preserve an existing period,
        // never manufacture a new full-duration repair window.
        if (Double.compare(a.getDouble("durability") / a.getDouble("maximum"), b.getDouble("durability") / b.getDouble("maximum")) == 0)
            result.putInt("grace", Math.max(a.getInt("grace"), b.getInt("grace")));
        return result;
    }
    public static void restore(Level level, BlockPos pos, CompoundTag data) {
        if (data.isEmpty() || level.isClientSide) return;
        var fault = BlockEntityBehaviour.get(level.getBlockEntity(pos), FaultBehaviour.TYPE);
        if (fault != null) { fault.restoreSnapshot(data); fault.blockEntity.sendData(); }
    }
    public static Map<BlockPos, CompoundTag> chain(Level level, BlockPos pos, BlockState state) {
        Map<BlockPos, CompoundTag> result = new LinkedHashMap<>();
        if (level.isClientSide || !AllBlocks.BELT.has(state)) return result;
        result.put(pos, snapshot(level, pos));
        for (boolean forward : new boolean[]{true, false}) {
            BlockPos next = BeltBlock.nextSegmentPosition(state, pos, forward);
            for (int i = 0; next != null && i < 1000 && level.isLoaded(next) && AllBlocks.BELT.has(level.getBlockState(next)); i++) {
                result.put(next, snapshot(level, next));
                next = BeltBlock.nextSegmentPosition(level.getBlockState(next), next, forward);
            }
        }
        return result;
    }
    public static CompoundTag weakest(Level level, BlockPos pos) {
        CompoundTag result = new CompoundTag();
        for (var data : chain(level, pos, level.getBlockState(pos)).values()) result = weaker(result, data);
        return result;
    }
    public static void relay(Level level, BlockPos start, ItemStack connector) {
        CompoundTag data = FaultBehaviour.savedSnapshot(connector.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag());
        var chain = chain(level, start, level.getBlockState(start));
        for (var existing : chain.values()) data = weaker(data, existing);
        for (BlockPos pos : chain.keySet()) restore(level, pos, data);
    }
}
