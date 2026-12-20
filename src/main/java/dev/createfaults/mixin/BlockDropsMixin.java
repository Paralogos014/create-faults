package dev.createfaults.mixin;

import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import com.simibubi.create.foundation.block.IBE;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

/** Covers ordinary mining, explosions and Create's direct wrench-to-inventory loot path. */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockDropsMixin {
    @Inject(method = "getDrops", at = @At("RETURN"), cancellable = true)
    private void createFaults$preserveWear(LootParams.Builder params, CallbackInfoReturnable<List<ItemStack>> cir) {
        var entity = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        FaultBehaviour behaviour = BlockEntityBehaviour.get(entity, FaultBehaviour.TYPE);
        if (behaviour == null || !behaviour.ensureState()) return;
        if (behaviour.state().destroyed()) {
            cir.setReturnValue(behaviour.scrapDrops());
            return;
        }
        for (ItemStack stack : cir.getReturnValue()) {
            // Encased shafts/gears drop the underlying kinetic block instead of themselves.
            boolean kineticPart = entity instanceof KineticBlockEntity && stack.getItem() instanceof BlockItem item
                && item.getBlock() instanceof IBE<?> target && KineticBlockEntity.class.isAssignableFrom(target.getBlockEntityClass());
            if (kineticPart || stack.is(entity.getBlockState().getBlock().asItem())) {
                behaviour.preserveOnDrop(stack);
                if (com.simibubi.create.AllItems.BELT_CONNECTOR.isIn(stack) && entity.getLevel() != null) {
                    var data = stack.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA).copyTag();
                    data.put(FaultBehaviour.KEY, dev.createfaults.integration.BeltWear.weakest(entity.getLevel(), entity.getBlockPos()));
                    stack.set(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA, net.minecraft.world.item.component.CustomData.of(data));
                }
            }
        }
    }
}
