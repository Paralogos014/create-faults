package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.createfaults.precision.HarvestPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Contraptions carry material grades by local position without faking block entities or update tags. */
@Mixin(value = Contraption.class, remap = false)
public abstract class PurityContraptionMixin {
    @Unique private CompoundTag faults$assays;

    @Inject(method = "addBlock", at = @At("RETURN"))
    private void faults$capture(Level level, BlockPos pos, Pair<StructureBlockInfo, BlockEntity> pair, CallbackInfo ci) {
        if (!(level instanceof ServerLevel server)) return;
        int purity = HarvestPurity.capture(server, pos, pair.getKey().state());
        if (purity < 0) return;
        if (faults$assays == null) faults$assays = new CompoundTag();
        BlockPos local = pos.subtract(((Contraption) (Object) this).anchor);
        HarvestPurity.writeMark(faults$assays, Long.toString(local.asLong()), purity);
    }

    @Inject(method = "writeNBT", at = @At("RETURN"))
    private void faults$save(HolderLookup.Provider registries, boolean spawnPacket, CallbackInfoReturnable<CompoundTag> cir) {
        if (!spawnPacket && faults$assays != null && !faults$assays.isEmpty())
            cir.getReturnValue().put("CreateFaultsMaterialGrades", faults$assays.copy());
    }

    @Inject(method = "readNBT", at = @At("RETURN"))
    private void faults$read(Level world, CompoundTag tag, boolean spawnData, CallbackInfo ci) {
        faults$assays = tag.contains("CreateFaultsMaterialGrades", Tag.TAG_COMPOUND)
            ? tag.getCompound("CreateFaultsMaterialGrades").copy() : null;
    }

    @WrapOperation(method = "addBlocksToWorld", at = @At(value = "INVOKE", ordinal = 0, target =
        "Lcom/simibubi/create/content/contraptions/StructureTransform;apply(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
    private BlockPos faults$select(StructureTransform transform, BlockPos local, Operation<BlockPos> original,
                                  @Share("materialGrade") LocalIntRef grade) {
        grade.set(-1);
        if (faults$assays != null) {
            String key = Long.toString(local.asLong());
            grade.set(HarvestPurity.readMark(faults$assays, key));
        }
        return original.call(transform, local);
    }

    @WrapOperation(method = "addBlocksToWorld", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean faults$restore(Level world, BlockPos pos, BlockState state, int flags, Operation<Boolean> original,
                                   @Share("materialGrade") LocalIntRef grade) {
        boolean changed = original.call(world, pos, state, flags);
        if (changed && grade.get() >= 0 && world instanceof ServerLevel server)
            HarvestPurity.restore(server.getChunkAt(pos), pos, state, grade.get());
        return changed;
    }

    @WrapOperation(method = "addBlocksToWorld", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/block/Block;dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;)V"))
    private void faults$blocked(BlockState state, LevelAccessor world, BlockPos pos, BlockEntity entity,
                                Operation<Void> original, @Share("materialGrade") LocalIntRef grade) {
        if (grade.get() >= 0 && world instanceof ServerLevel server)
            HarvestPurity.displaced(server, pos, state, grade.get(), () -> original.call(state, world, pos, entity));
        else original.call(state, world, pos, entity);
    }
}
