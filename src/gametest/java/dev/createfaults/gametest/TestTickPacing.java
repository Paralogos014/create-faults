package dev.createfaults.gametest;

import dev.createfaults.CreateFaults;
import net.minecraft.gametest.framework.GameTestServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Match a normal server so async chunk promotion and the physics scheduler can make progress. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class TestTickPacing {
    private static final java.lang.reflect.Field NEXT_TICK;
    static {
        try {
            NEXT_TICK = net.minecraft.server.MinecraftServer.class.getDeclaredField("nextTickTimeNanos");
            NEXT_TICK.setAccessible(true);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }
    public static long lastWaitNanos;
    @SubscribeEvent public static void after(ServerTickEvent.Post event) {
        if (!(event.getServer() instanceof GameTestServer)) return;
        long started = System.nanoTime();
        long target;
        try { target = NEXT_TICK.getLong(event.getServer()); }
        catch (IllegalAccessException e) { throw new AssertionError(e); }
        long remaining;
        // Wait after work: waiting in Pre consumes the server's budget for asynchronous chunk unloads.
        // Post runs after Minecraft records its tick cost, so this artificial wait is not in MSPT.
        // Follow Minecraft's deadline, allowing catch-up; fixed 50ms sleeps accumulate scheduling lag.
        while ((remaining = target - System.nanoTime()) > 0) java.util.concurrent.locks.LockSupport.parkNanos(remaining);
        lastWaitNanos = System.nanoTime() - started;
    }
}
