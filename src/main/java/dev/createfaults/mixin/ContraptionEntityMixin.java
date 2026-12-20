package dev.createfaults.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import dev.createfaults.integration.ContraptionWear;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContraptionEntity.class)
public abstract class ContraptionEntityMixin implements ContraptionWear.Owner {
    @Unique private ContraptionWear createFaults$wear;
    @Override public ContraptionWear createFaults$wear() {
        if (createFaults$wear == null) createFaults$wear = new ContraptionWear((AbstractContraptionEntity) (Object) this);
        return createFaults$wear;
    }
    @Inject(method = "tick", at = @At("HEAD"))
    private void createFaults$tick(CallbackInfo ci) { createFaults$wear().tick(); }
    @Inject(method = "tick", at = @At("RETURN"))
    private void createFaults$scrap(CallbackInfo ci) { createFaults$wear().finishTick(); }
    @Inject(method = "writeAdditional", at = @At("HEAD"), remap = false)
    private void createFaults$save(net.minecraft.nbt.CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries, boolean spawnPacket, CallbackInfo ci) {
        createFaults$wear().flush();
    }
    @Inject(method = "disassemble", at = @At("HEAD"), remap = false)
    private void createFaults$disassemble(CallbackInfo ci) { createFaults$wear().flush(); }
    @Inject(method = "isActorActive", at = @At("RETURN"), cancellable = true, remap = false)
    private void createFaults$active(MovementContext context, MovementBehaviour actor, CallbackInfoReturnable<Boolean> cir) {
        if (!createFaults$wear().allow(context)) cir.setReturnValue(false);
    }
    @WrapOperation(method = "tickActors", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/api/behaviour/movement/MovementBehaviour;tick(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;)V"), remap = false)
    private void createFaults$gateTick(MovementBehaviour actor, MovementContext context, Operation<Void> original) {
        if (createFaults$wear().allow(context)) original.call(actor, context);
    }
    @WrapOperation(method = "tickActors", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/api/behaviour/movement/MovementBehaviour;visitNewPosition(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;)V"), remap = false)
    private void createFaults$gateVisit(MovementBehaviour actor, MovementContext context, BlockPos pos, Operation<Void> original) {
        if (createFaults$wear().allow(context)) original.call(actor, context, pos);
    }
    @Inject(method = "handlePlayerInteraction", at = @At("HEAD"), cancellable = true, remap = false)
    private void createFaults$repair(Player player, BlockPos pos, Direction face, InteractionHand hand, CallbackInfoReturnable<Boolean> cir) {
        if (createFaults$wear().repair(player, pos, hand)) cir.setReturnValue(true);
    }
}
