package dev.createfaults.networktest;

import dev.createfaults.CreateFaults;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Development probe/ack channel. Excluded from release jars. */
public record VerificationPayload(int phase, CompoundTag data) implements CustomPacketPayload {
    public static final Type<VerificationPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "verification"));
    public static final StreamCodec<RegistryFriendlyByteBuf, VerificationPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, VerificationPayload::phase, ByteBufCodecs.COMPOUND_TAG, VerificationPayload::data, VerificationPayload::new);
    @Override public Type<VerificationPayload> type() { return TYPE; }
    @EventBusSubscriber(modid = CreateFaults.ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
            event.registrar("verification-1").playBidirectional(TYPE, CODEC, (packet, context) -> {
                if (context.flow().isClientbound()) NetworkClient.receive(packet);
                else NetworkAcceptance.ack((net.minecraft.server.level.ServerPlayer) context.player(), packet);
            });
        }
    }
}
