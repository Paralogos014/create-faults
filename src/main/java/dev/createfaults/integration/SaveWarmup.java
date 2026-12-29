package dev.createfaults.integration;

import com.google.gson.GsonBuilder;
import dev.createfaults.CreateFaults;
import net.minecraft.FileUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Map;

/** Recover pending player files even if the server was restarted with fast saves disabled. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class SaveWarmup {
    private SaveWarmup() {}

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void beforeLogin(ServerAboutToStartEvent event) {
        PlayerCheckpoints.recover(event.getServer());
        if (!event.getServer().isDedicatedServer() || !PlayerSaveBuffer.preparationsEnabled()) return;
        long start = System.nanoTime();
        try {
            for (var key : new LevelResource[]{LevelResource.PLAYER_STATS_DIR, LevelResource.PLAYER_ADVANCEMENTS_DIR}) {
                Path directory = event.getServer().getWorldPath(key);
                if (PlayerJsonFiles.local(directory)) FileUtil.createDirectoriesSafe(directory);
            }
            // Force initialization of the compression and progress codecs outside gameplay.
            PlayerSaveBuffer.encode(OutputStream.nullOutputStream(), out -> NbtIo.writeCompressed(new CompoundTag(), out));
            PreparedProgress.build(Map.of(), new GsonBuilder().setPrettyPrinting().create());
            if (PlayerCheckpoints.enabled()) PlayerJournal.warmup(event.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR));
            CreateFaults.LOGGER.info("Dedicated save warmup took {} us", (System.nanoTime()-start)/1000);
        } catch (IOException | RuntimeException failure) {
            CreateFaults.LOGGER.debug("Save warmup skipped, regular saves remain enabled", failure);
        }
    }
}
