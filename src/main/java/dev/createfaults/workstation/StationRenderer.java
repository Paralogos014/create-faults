package dev.createfaults.workstation;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import dev.createfaults.CreateFaults;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class StationRenderer implements BlockEntityRenderer<MaterialStationEntity> {
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(Workstations.STATION.get(), context -> new StationRenderer());
    }

    @Override public void render(MaterialStationEntity station, float partialTick, PoseStack pose,
                                 MultiBufferSource buffers, int light, int overlay) {
        // These two blocks have no Flywheel visual, so render their real through-shaft on either backend.
        KineticBlockEntityRenderer.renderRotatingKineticBlock(station,
            KineticBlockEntityRenderer.shaft(Direction.Axis.Y), pose, buffers.getBuffer(RenderType.solid()), light);
    }
}
