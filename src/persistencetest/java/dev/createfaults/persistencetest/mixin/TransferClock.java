package dev.createfaults.persistencetest.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Only shortens the wait until the first natural save in the isolated two-player test. */
@Mixin(MinecraftServer.class)
public interface TransferClock {
    @Accessor("ticksUntilAutosave") void faults$nextTransferSave(int ticks);
}
