package dev.createfaults.persistencetest;

import com.mojang.authlib.GameProfile;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.*;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** Headless player with normal game logic and an in-JVM packet sink. No login service, TCP or renderer. */
final class LoadPlayer extends Connection {
    private final int index;
    private final ServerPlayer player;
    private final double x, z;
    private final ProtocolInfo<ClientGamePacketListener> outbound;
    private final ByteBuf bytes = Unpooled.buffer(4096);
    private final EmbeddedChannel wire;
    private PacketListener listener;
    private int teleport = -1, chunkBatches;
    private Long keepAlive;
    private boolean playing;
    long packets, encoded, movements, chunks;
    private static final java.util.Map<Class<?>, long[]> totals = new java.util.IdentityHashMap<>();

    static void dumpPackets(String stage) throws java.io.IOException {
        var grouped = new java.util.TreeMap<String, long[]>();
        totals.forEach((type, counts) -> {
            var row = grouped.computeIfAbsent(type.getSimpleName(), ignored -> new long[2]);
            row[0] += counts[0];
            row[1] += counts[1];
        });
        java.nio.file.Files.writeString(java.nio.file.Path.of("evidence/packets-" + stage + ".json"),
            new com.google.gson.Gson().toJson(grouped));
        totals.clear();
    }

    LoadPlayer(ServerLevel level, int index, int lines) {
        super(PacketFlow.SERVERBOUND);
        this.index = index;
        wire = new EmbeddedChannel(this);
        NetworkRegistry.configureMockConnection(this);
        outbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(level.registryAccess(), ConnectionType.NEOFORGE));
        int side = (int) Math.ceil(Math.sqrt((lines + 3) / 4));
        x = 1024 + 8 + (index / 4 % side) * 16;
        z = 1024 + 2 + (index / 4 / side) * 16 + index % 4 * 3;
        String name = "Bench" + index;
        var profile = new GameProfile(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)), name);
        var info = ClientInformation.createDefault();
        var server = level.getServer();
        player = new ServerPlayer(server, level, profile, info);
        player.absMoveTo(x, 307, z, 0, 0);
        server.getPlayerList().placeNewPlayer(this, player, new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        player.getInventory().setItem(8, MaterialPurity.set(new ItemStack(Items.COAL, 1 + index % 64),
            30 + index % 60, java.util.Map.of(Minerals.IRON, 70 - index % 60)));
        player.getInventory().setItem(39, new ItemStack(Items.IRON_HELMET));
        playing = true;
    }

    @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 31000 + index); }
    @Override public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocol, T handler) { listener = handler; }
    @Override public PacketListener getPacketListener() { return listener; }

    @Override public void send(Packet<?> packet, PacketSendListener callback, boolean flush) {
        if (packet instanceof ClientboundKeepAlivePacket ping) keepAlive = ping.getId();
        if (packet instanceof ClientboundPlayerPositionPacket position) teleport = position.getId();
        if (packet instanceof ClientboundChunkBatchFinishedPacket batch) {
            chunkBatches++;
            chunks += batch.batchSize();
        }
        if (playing) encode(packet);
        if (callback != null) callback.onSuccess();
    }

    @SuppressWarnings("unchecked")
    private void encode(Packet<?> packet) {
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (var part : bundle.subPackets()) encode(part);
            return;
        }
        bytes.clear();
        outbound.codec().encode(bytes, (Packet<? super ClientGamePacketListener>)packet);
        encoded += bytes.readableBytes();
        if (LoadAcceptance.PROFILE) {
            var data = totals.get(packet.getClass());
            if (data == null) totals.put(packet.getClass(), data = new long[2]);
            data[0]++;
            data[1] += bytes.readableBytes();
        }
        packets++;
    }

    void step(int tick) {
        check(isConnected() && !player.isRemoved() && player.connection == listener, "Disconnected load player " + index);
        var endpoint = player.connection;
        if (teleport >= 0) {
            endpoint.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(teleport));
            teleport = -1;
        }
        if (keepAlive != null) {
            endpoint.handleKeepAlive(new ServerboundKeepAlivePacket(keepAlive));
            keepAlive = null;
        }
        while (chunkBatches > 0) {
            endpoint.chunkSender.onChunkBatchReceivedByClient(8);
            chunkBatches--;
        }
        double angle = tick * .06 + index;
        endpoint.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(x + Math.sin(angle) * 3, 307, z + Math.cos(angle),
            (float)(tick * 3 % 360), 25, false));
        movements++;
        // In-memory connections are deliberately outside ServerConnectionListener's socket list.
        endpoint.tick();
        wire.runPendingTasks();
    }

    void closePlayer() {
        playing = false;
        player.getServer().getPlayerList().remove(player);
        wire.finishAndReleaseAll();
        bytes.release();
    }
}
