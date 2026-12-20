package dev.createfaults.network;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.ContraptionWear;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Server-authoritative, bounded batches. No client can submit a durability value. */
public record ContraptionWearPayload(int entityId, CompoundTag states) implements CustomPacketPayload {
    public static final Type<ContraptionWearPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "contraption_wear"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ContraptionWearPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, ContraptionWearPayload::entityId, ByteBufCodecs.COMPOUND_TAG, ContraptionWearPayload::states, ContraptionWearPayload::new);
    @Override public Type<ContraptionWearPayload> type() { return TYPE; }
    public static void handle(ContraptionWearPayload packet, IPayloadContext context) {
        if (context.player().level().getEntity(packet.entityId) instanceof AbstractContraptionEntity entity)
            ContraptionWear.of(entity).receive(packet.states);
    }
}
