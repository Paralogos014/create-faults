package dev.createfaults.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBox;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ValueBox.TextValueBox.class, remap = false)
public abstract class MotorTextMixin extends ValueBox {
    @Shadow Component text;

    private MotorTextMixin(Component label, AABB bounds, BlockPos pos) { super(label, bounds, pos); }

    @Inject(method = "renderContents", at = @At("HEAD"), cancellable = true)
    private void faults$centerDigits(PoseStack poses, MultiBufferSource buffers, CallbackInfo ci) {
        if (!AllBlocks.CREATIVE_MOTOR.has(blockState) || transform == null || transform.getOverrideColor() != -1) return;
        var font = Minecraft.getInstance().font;
        int width = font.width(text);
        if (width == 0) return;
        // Stable center for signed and variable-width speeds. The panel is at z=4 in font units.
        // Keep the text above Create's highlight with a 1/512 block clearance from the housing.
        float size = Math.min(2.25f, 27f / width);
        poses.pushPose();
        poses.translate(0, 0, 4.25);
        poses.scale(size, size, 1);
        font.drawInBatch8xOutline(text.getVisualOrderText(), -(width - 1) * .5f, -3.5f, 0xEDEDED,
            0xFF333333, poses.last().pose(), buffers, 0xF000F0);
        poses.popPose();
        ci.cancel();
    }
}
