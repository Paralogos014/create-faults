package dev.createfaults.smoke;

import dev.createfaults.CreateFaults;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Development-only boot check. Never included in a normal release build. */
@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class ClientSmoke {
    private static int ticks;
    private static boolean finished;

    @SubscribeEvent
    public static void afterTick(ClientTickEvent.Post event) {
        if (finished) return;
        var client = Minecraft.getInstance();
        if (client.getOverlay() == null && client.screen != null) {
            String screen = client.screen.getClass().getSimpleName();
            if (screen.equals("TitleScreen") || screen.equals("AccessibilityOnboardingScreen")) {
                finished = true;
                if (!net.neoforged.fml.ModList.get().isLoaded("sable")) {
                    var poses = new com.mojang.blaze3d.vertex.PoseStack();
                    if (dev.createfaults.client.MotorProjection.anchor(poses, net.minecraft.core.BlockPos.ZERO, net.minecraft.world.phys.Vec3.ZERO)
                        || !poses.clear()) throw new AssertionError("Create-only motor transform changed");
                    var motor = com.simibubi.create.AllBlocks.CREATIVE_MOTOR.getDefaultState();
                    var pos = net.minecraft.core.BlockPos.ZERO;
                    var face = new com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform.Sided() {
                        @Override protected net.minecraft.world.phys.Vec3 getSouthLocation() { return pos.getCenter(); }
                    };
                    for (String value : new String[]{"1","64","128","-256"}) {
                        var box = new com.simibubi.create.foundation.blockEntity.behaviour.ValueBox.TextValueBox(
                            net.minecraft.network.chat.Component.empty(),new net.minecraft.world.phys.AABB(pos),pos,motor,
                            net.minecraft.network.chat.Component.literal(value));
                        box.transform(face);
                        try (var data = new com.mojang.blaze3d.vertex.ByteBufferBuilder(65536)) {
                            var builder = new com.mojang.blaze3d.vertex.BufferBuilder(data,
                                com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,
                                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
                            box.renderContents(poses,type->builder);
                            try (var vertices = builder.buildOrThrow()) {
                                if (!poses.clear() || !poses.last().pose().equals(new org.joml.Matrix4f()))
                                    throw new AssertionError("Unbalanced motor label " + value);
                            }
                        }
                    }
                    CreateFaults.LOGGER.info("FAULTS_CREATE_ONLY_MOTOR_PASSED");
                }
                CreateFaults.LOGGER.info("CREATE_FAULTS_CLIENT_SMOKE_PASSED: {}", screen);
                client.stop();
            }
        }
        if (++ticks > 1200) {
            finished = true;
            CreateFaults.LOGGER.error("Client smoke test timed out before reaching the menu");
            client.stop();
        }
    }
}
