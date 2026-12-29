package dev.createfaults.feeding;

import dev.createfaults.CreateFaults;
import dev.createfaults.precision.MixtureIndex;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;

/** Two-phase workbench placement. Neither request carries inventory data, amounts or result stacks. */
public final class Feeding {
    private Feeding() {}

    static final int INTERVAL = 5;
    static final int MAX_WAIT = 120;
    static final int PER_TICK = 8;
    private static final int MAX_QUEUED = 256;
    private static final long BUDGET_NS = 2_000_000;
    private static final int TIMEOUT = 600;
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private static final LinkedHashMap<ServerPlayer, Queued> QUEUE = new LinkedHashMap<>();
    private static long nextToken;

    private static final class Session {
        long next;
        Pending pending;
    }
    private record Pending(long token, long expires, WeakReference<CraftingMenu> menu, int state,
                           Object generation, FeedPlan plan) {}
    private record Queued(Request request, CraftingMenu menu, int state, Object generation, long expires,
                          BiConsumer<ServerPlayer, Preview> reply) {}

    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("3")
            .playToServer(Request.TYPE, Request.CODEC, (request, context) -> {
                if (context.player() instanceof ServerPlayer player)
                    enqueue(player, request, PacketDistributor::sendToPlayer);
            })
            .playToClient(Preview.TYPE, Preview.CODEC, (reply, context) -> FeedScreen.receive(reply))
            .playToServer(Confirm.TYPE, Confirm.CODEC, (request, context) -> {
                if (context.player() instanceof ServerPlayer player) confirm(player, request);
            }));
        NeoForge.EVENT_BUS.addListener((PlayerContainerEvent.Close event) -> {
            if (event.getEntity() instanceof ServerPlayer player && event.getContainer() instanceof CraftingMenu) {
                QUEUE.remove(player);
                var session = SESSIONS.get(player);
                if (session != null) session.pending = null;
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                QUEUE.remove(player);
                SESSIONS.remove(player);
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            QUEUE.clear();
            SESSIONS.clear();
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> {
            long now = event.getServer().overworld().getGameTime();
            if (!QUEUE.isEmpty()) drain(now);
            if (now % 100 == 0 && !SESSIONS.isEmpty()) SESSIONS.values().removeIf(s ->
                s.next <= now && (s.pending == null || s.pending.expires < now));
        });
    }

    // Only server-thread handlers touch this FIFO. Replacing a request keeps that player's place
    // in line. Do not hold a network context or run any recipe checks on the packet arrival path.
    static void enqueue(ServerPlayer player, Request request, BiConsumer<ServerPlayer, Preview> reply) {
        if (!(player.containerMenu instanceof CraftingMenu menu) || menu.getClass() != CraftingMenu.class
            || menu.containerId != request.menuId || player.hasDisconnected()
            || QUEUE.size() >= MAX_QUEUED && !QUEUE.containsKey(player)) return;
        var session = SESSIONS.get(player);
        if (session != null) session.pending = null;
        QUEUE.put(player, new Queued(request, menu, menu.getStateId(), generation(player),
            player.serverLevel().getGameTime() + MAX_WAIT, reply));
    }

    private static void drain(long now) {
        long start = System.nanoTime();
        int remaining = QUEUE.size(), processed = 0;
        // At most one pass through the original queue. Cooling players go to the back.
        // Complete each individual match atomically, then check the soft time budget.
        while (remaining-- > 0 && processed < PER_TICK && !QUEUE.isEmpty()) {
            if (processed > 0 && System.nanoTime() - start >= BUDGET_NS) break;
            var entry = QUEUE.pollFirstEntry();
            var player = entry.getKey();
            var task = entry.getValue();
            if (now > task.expires || player.hasDisconnected() || player.containerMenu != task.menu
                || task.menu.getStateId() != task.state || generation(player) != task.generation) continue;
            var session = SESSIONS.get(player);
            if (session != null && now < session.next) {
                QUEUE.put(player, task);
                continue;
            }
            processed++;
            var preview = preview(player, task.request);
            if (preview != null) task.reply.accept(player, preview);
        }
    }

    record Request(int menuId, int serial, String recipe, boolean substitutes, boolean steel)
            implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "feed_request"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Request::menuId, ByteBufCodecs.VAR_INT, Request::serial,
            ByteBufCodecs.stringUtf8(256), Request::recipe,
            ByteBufCodecs.BOOL, Request::substitutes, ByteBufCodecs.BOOL, Request::steel, Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    record Preview(int menuId, int serial, long token, int minimum, List<ItemStack> grid, ItemStack output)
            implements CustomPacketPayload {
        static final Type<Preview> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "feed_preview"));
        static final StreamCodec<RegistryFriendlyByteBuf, Preview> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Preview::menuId, ByteBufCodecs.VAR_INT, Preview::serial,
            ByteBufCodecs.VAR_LONG, Preview::token, ByteBufCodecs.VAR_INT, Preview::minimum,
            ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(9)), Preview::grid,
            ItemStack.OPTIONAL_STREAM_CODEC, Preview::output, Preview::new);
        @Override public Type<Preview> type() { return TYPE; }
    }

    record Confirm(int menuId, long token) implements CustomPacketPayload {
        static final Type<Confirm> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "feed_confirm"));
        static final StreamCodec<RegistryFriendlyByteBuf, Confirm> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Confirm::menuId, ByteBufCodecs.VAR_LONG, Confirm::token, Confirm::new);
        @Override public Type<Confirm> type() { return TYPE; }
    }

    static boolean empty(CraftingMenu menu) {
        if (!menu.getCarried().isEmpty()) return false;
        for (int slot = 0; slot <= 9; slot++) if (menu.getSlot(slot).hasItem()) return false;
        return true;
    }

    private static boolean valid(ServerPlayer player, int id) {
        return player.isAlive() && !player.isSpectator() && player.containerMenu.getClass() == CraftingMenu.class
            && player.containerMenu.containerId == id && player.containerMenu.stillValid(player)
            && empty((CraftingMenu)player.containerMenu);
    }

    private static Object generation(ServerPlayer player) {
        return ((MixtureIndex.Owner)player.serverLevel().getRecipeManager()).faults$generation();
    }

    // Payload handlers run on the server thread. One preview per player, including failed probes.
    static Preview preview(ServerPlayer player, Request request) {
        var session = SESSIONS.computeIfAbsent(player, p -> new Session());
        long now = player.serverLevel().getGameTime();
        if (now < session.next) return null;
        session.next = now + INTERVAL;
        session.pending = null;
        var id = ResourceLocation.tryParse(request.recipe);
        if (id != null && valid(player, request.menuId)) {
            var menu = (CraftingMenu)player.containerMenu;
            var plan = FeedPlan.resolve(player, id, new FeedPlan.Options(request.substitutes, request.steel));
            if (plan != null) {
                var ticket = new Pending(++nextToken, now + TIMEOUT, new WeakReference<>(menu),
                    menu.getStateId(), generation(player), plan);
                session.pending = ticket;
                return new Preview(request.menuId, request.serial, ticket.token, plan.minimum, plan.grid, plan.result);
            }
        }
        return new Preview(request.menuId, request.serial, 0, 0, List.of(), ItemStack.EMPTY);
    }

    static boolean confirm(ServerPlayer player, Confirm request) {
        var session = SESSIONS.get(player);
        if (session == null || session.pending == null || session.pending.token != request.token) return false;
        var ticket = session.pending;
        session.pending = null;
        if (ticket.menu.get() == player.containerMenu && valid(player, request.menuId)
            && ticket.state == player.containerMenu.getStateId() && ticket.generation == generation(player)
            && player.serverLevel().getGameTime() <= ticket.expires
            && ticket.plan.commit(player, (CraftingMenu)player.containerMenu)) return true;
        player.displayClientMessage(Component.translatable("create_faults.feed.changed"), true);
        return false;
    }
}
