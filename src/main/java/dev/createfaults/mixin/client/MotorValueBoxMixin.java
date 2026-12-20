package dev.createfaults.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBox;
import dev.createfaults.client.MotorProjection;
import net.createmod.catnip.render.SuperRenderTypeBuffer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ValueBox.class, remap = false)
public abstract class MotorValueBoxMixin {
    @Shadow protected BlockPos pos;
    @Shadow protected BlockState blockState;

    // Sable redirects translate itself. Let that run, then correct only the motor's plot-space origin.
    @Inject(method = "render", at = @At(value = "INVOKE", target =
        "Lcom/simibubi/create/foundation/blockEntity/behaviour/ValueBoxTransform;transform(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void faults$anchorMotor(PoseStack poses, SuperRenderTypeBuffer buffer, Vec3 camera, float partial, CallbackInfo ci) {
        if (AllBlocks.CREATIVE_MOTOR.has(blockState)) MotorProjection.anchor(poses, pos, camera);
    }
}
