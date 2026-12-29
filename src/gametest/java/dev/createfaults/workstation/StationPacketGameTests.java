package dev.createfaults.workstation;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.precision.MaterialPurity;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class StationPacketGameTests {
    private static final String SYNC = "CreateFaultsSync";

    private static MaterialStationEntity install(GameTestHelper h, boolean blend) {
        var pos = new BlockPos(blend ? 3 : 1, 2, 2);
        h.setBlock(pos, blend ? Workstations.BLENDER.get() : Workstations.PURIFIER.get());
        MaterialStationEntity station = h.getBlockEntity(pos);
        h.assertTrue(station.getBehaviour(FaultBehaviour.TYPE).ensureState(), "Uninitialized station");
        station.setSetting(blend ? 3 : 90);
        h.assertTrue(station.feed(MaterialPurity.set(new ItemStack(Items.RAW_IRON), 60,
            Map.of(Minerals.REDSTONE, 25, Minerals.COPPER, 15))), "First stock was rejected");
        if (blend) h.assertTrue(station.feed(MaterialPurity.set(new ItemStack(Items.RAW_IRON), 80,
            Map.of(Minerals.COPPER, 20))), "Second stock was rejected");
        station.setRedstoneControl(true);
        return station;
    }

    // Each recipient owns a different buffer. No worker reads the live block entity or level.
    private static byte[] roundTrip(RegistryAccess access, ClientboundBlockEntityDataPacket packet) {
        var bytes = new RegistryFriendlyByteBuf(Unpooled.buffer(), access, ConnectionType.NEOFORGE);
        try {
            ClientboundBlockEntityDataPacket.STREAM_CODEC.encode(bytes, packet);
            var encoded = ByteBufUtil.getBytes(bytes);
            var read = ClientboundBlockEntityDataPacket.STREAM_CODEC.decode(bytes);
            if (bytes.isReadable() || !packet.getPos().equals(read.getPos()) || packet.getType() != read.getType()
                || read.getTag().getClass() != CompoundTag.class || !read.getTag().equals(packet.getTag()))
                throw new AssertionError("Packet fields changed during encode/decode");
            return encoded;
        } finally {
            bytes.release();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void stationBroadcastMatchesVanillaForEveryRecipient(GameTestHelper h) {
        var access = h.getLevel().registryAccess();
        try (var workers = Executors.newFixedThreadPool(4)) {
            for (boolean blend : new boolean[]{false, true}) {
                var station = install(h, blend);
                var vanilla = ClientboundBlockEntityDataPacket.create(station);
                var expected = roundTrip(access, vanilla);
                var packet = station.getUpdatePacket();
                var direct = station.writeClient(new CompoundTag(), access);
                h.assertTrue(packet.getTag() instanceof StationUpdateTag && vanilla.getTag().getClass() == CompoundTag.class
                    && direct.getClass() == CompoundTag.class && direct.contains(SYNC)
                    && direct.equals(vanilla.getTag()) && direct.equals(packet.getTag()), "Unexpected client tag path");
                CompletableFuture<?>[] tasks = new CompletableFuture<?>[4];
                for (int i = 0; i < tasks.length; i++) {
                    tasks[i] = CompletableFuture.runAsync(() -> {
                        for (int n = 0; n < 24; n++)
                            if (!Arrays.equals(expected, roundTrip(access, packet)))
                                throw new AssertionError("Broadcast bytes differ from the vanilla packet");
                    }, workers);
                }
                CompletableFuture.allOf(tasks).join();
                var mirror = new MaterialStationEntity(station.getBlockPos(), station.getBlockState());
                var client = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(expected), access, ConnectionType.NEOFORGE);
                try {
                    mirror.readClient(ClientboundBlockEntityDataPacket.STREAM_CODEC.decode(client).getTag(), access);
                } finally {
                    client.release();
                }
                h.assertTrue(station.setting() == mirror.setting() && mirror.redstoneControl()
                    && station.getBehaviour(FaultBehaviour.TYPE).snapshot().equals(mirror.getBehaviour(FaultBehaviour.TYPE).snapshot()),
                    "Station or wear metadata diverged");
                for (int i = 0; i < station.inventory().getSlots(); i++)
                    h.assertTrue(ItemStack.matches(station.inventory().getStackInSlot(i), mirror.inventory().getStackInSlot(i)),
                        "Stock count or components diverged in slot " + i);
                station.take();
                h.assertTrue(Arrays.equals(expected, roundTrip(access, packet))
                    && !Arrays.equals(expected, roundTrip(access, station.getUpdatePacket())),
                    "An in-flight update followed the live inventory or the next update reused its contents");
            }
        }
        CreateFaults.LOGGER.info("FAULTS_STATION_BROADCAST_PASSED stations=2 recipients=96 readers=4");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void stationPacketHonorsThirdPartyEditsWithoutChangingStoredState(GameTestHelper h) {
        var access = h.getLevel().registryAccess();
        var large = new CompoundTag();
        large.putByteArray("largePayload", new byte[33 * 1024]);
        var custom = new CompoundTag() {};
        h.assertTrue(StationUpdateTag.wrap(large) == large && StationUpdateTag.wrap(custom) == custom,
            "Large or custom NBT should keep the original serializer");
        for (boolean blend : new boolean[]{false, true}) {
            var station = install(h, blend);
            var disk = station.saveWithFullMetadata(access);
            var vanilla = ClientboundBlockEntityDataPacket.create(station);
            var original = roundTrip(access, vanilla);
            h.assertTrue(disk.getClass() == CompoundTag.class && disk.contains(FaultBehaviour.KEY) && !disk.contains(SYNC),
                "Broadcast encoding leaked into storage");
            for (int kind = 0; kind < 3; kind++) {
                var packet = station.getUpdatePacket();
                var tag = packet.getTag();
                h.assertTrue(tag instanceof StationUpdateTag && Arrays.equals(original, roundTrip(access, packet)),
                    "Unexpected initial update");
                switch (kind) {
                    case 0 -> tag.putInt("MaterialSetting", 7);
                    case 1 -> tag.getCompound("MaterialSlot0").putInt("count", 2);
                    case 2 -> tag.getByteArray(SYNC)[0] ^= 1;
                }
                // Decode against the modified tag, including in-place edits invisible to a root put() hook.
                var edited = roundTrip(access, packet);
                h.assertTrue(!Arrays.equals(original, edited) && Arrays.equals(edited, roundTrip(access, packet))
                    && Arrays.equals(original, roundTrip(access, station.getUpdatePacket()))
                    && disk.equals(station.saveWithFullMetadata(access)), "Stale or escaped packet edit " + kind);
            }
        }
        h.succeed();
    }
}
