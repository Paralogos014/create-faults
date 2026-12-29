package dev.createfaults;

import com.mojang.logging.LogUtils;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.data.FaultProfiles;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.workstation.Workstations;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.neoforge.registries.DeferredItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;
import java.util.ArrayDeque;

@Mod(CreateFaults.ID)
public final class CreateFaults {
    public static final String ID = "create_faults";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final TagKey<Item> WRENCHES = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(ID, "maintenance_tools"));
    private static final ArrayDeque<FaultBehaviour> SCRAP_QUEUE = new ArrayDeque<>();
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister<net.minecraft.world.level.block.entity.BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    public static final java.util.function.Supplier<net.minecraft.world.level.block.entity.BlockEntityType<dev.createfaults.integration.PloughFaultBlockEntity>> PLOUGH_WEAR =
        BLOCK_ENTITIES.register("plough_wear", () -> net.minecraft.world.level.block.entity.BlockEntityType.Builder.of(
            dev.createfaults.integration.PloughFaultBlockEntity::new, com.simibubi.create.AllBlocks.MECHANICAL_PLOUGH.get()).build(null));
    public static final DeferredItem<Item> UNFINISHED = ITEMS.registerSimpleItem("unfinished_machine", new Item.Properties());
    public static final DeferredItem<Item> BLANK = ITEMS.registerSimpleItem("bearing_blank", new Item.Properties());
    public static final DeferredItem<Item> BUSHING = ITEMS.registerSimpleItem("precision_bushing", new Item.Properties());
    public static final DeferredItem<Item> POWDER = ITEMS.registerSimpleItem("andesite_alloy_powder", new Item.Properties());
    public static final DeferredItem<Item> CHARGE = ITEMS.registerSimpleItem("diamond_charge", new Item.Properties());
    public static final DeferredItem<Item> MANUAL = ITEMS.registerItem("workshop_manual",
        dev.createfaults.precision.WorkshopManual::new, new Item.Properties().stacksTo(1));
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    public static final java.util.function.Supplier<CreativeModeTab> WORKSHOP = TABS.register("workshop", () ->
        CreativeModeTab.builder().title(Component.translatable("itemGroup.create_faults.workshop"))
            .icon(BUSHING::toStack).displayItems((parameters, output) -> {
                output.accept(MANUAL.get());
                dev.createfaults.bag.Bags.display(output);
                output.accept(dev.createfaults.logistics.SortingDepot.ITEM.get());
                output.accept(CHARGE.get());
                output.accept(Workstations.PURIFIER_ITEM.get());
                output.accept(Workstations.BLENDER_ITEM.get());
                output.accept(POWDER.get());
                output.accept(BLANK.get());
                var bushing = BUSHING.toStack();
                net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    bushing, tag -> tag.putInt("CreateFaultsPrecision",80));
                output.accept(bushing);
                output.accept(UNFINISHED.get());
            }).build());

    public CreateFaults(IEventBus modBus) {
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        Workstations.register(modBus);
        dev.createfaults.bag.Bags.register(modBus);
        dev.createfaults.feeding.Feeding.register(modBus);
        dev.createfaults.logistics.SortingDepot.register(modBus);
        dev.createfaults.precision.GradedIngredient.register(modBus);
        dev.createfaults.precision.ByproductIngredient.register(modBus);
        dev.createfaults.precision.MixtureSmelting.register(modBus);
        dev.createfaults.precision.MixtureCraft.register(modBus);
        TABS.register(modBus);
        modBus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) ->
            event.registrar("3").playToClient(dev.createfaults.network.ContraptionWearPayload.TYPE,
                dev.createfaults.network.ContraptionWearPayload.CODEC, dev.createfaults.network.ContraptionWearPayload::handle));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.StartTracking event) -> {
            if (event.getTarget() instanceof com.simibubi.create.content.contraptions.AbstractContraptionEntity entity
                && event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)
                dev.createfaults.integration.ContraptionWear.of(entity).syncTo(player);
        });
        NeoForge.EVENT_BUS.addListener(this::reload);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStartedEvent event) ->
            dev.createfaults.precision.MixtureIndex.get(event.getServer().overworld()));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.OnDatapackSyncEvent event) -> {
            if (event.getPlayer() == null)
                dev.createfaults.precision.MixtureIndex.get(event.getPlayerList().getServer().overworld());
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.ItemTooltipEvent event) ->
            dev.createfaults.integration.MachineItems.tooltip(event.getItemStack(),event.getToolTip(), event.getFlags().isAdvanced()));
        // Run after protection handlers and respect already-cancelled interactions.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::interact);
        NeoForge.EVENT_BUS.addListener(this::afterTick);
        NeoForge.EVENT_BUS.addListener(this::serverStopped);
    }

    private void reload(AddReloadListenerEvent event) { event.addListener(new FaultProfiles()); }
    public static void queueScrap(FaultBehaviour behaviour) { SCRAP_QUEUE.addLast(behaviour); }
    private void afterTick(ServerTickEvent.Post event) {
        while (!SCRAP_QUEUE.isEmpty()) SCRAP_QUEUE.removeFirst().finishScrapping();
    }
    private void serverStopped(ServerStoppedEvent event) { SCRAP_QUEUE.clear(); }

    private void interact(PlayerInteractEvent.RightClickBlock event) {
        if (event.isCanceled() || event.getEntity().isShiftKeyDown() || !event.getEntity().mayBuild()
            || !event.getItemStack().is(WRENCHES)) return;
        FaultBehaviour behaviour = BlockEntityBehaviour.get(event.getLevel().getBlockEntity(event.getPos()), FaultBehaviour.TYPE);
        if (behaviour == null || behaviour.state() == null || !behaviour.state().jammed()) return;
        if (!event.getLevel().mayInteract(event.getEntity(), event.getPos())) return;
        if (!event.getLevel().isClientSide && behaviour.repair()) {
            event.getEntity().displayClientMessage(Component.translatable("create_faults.repaired"), true);
            event.getLevel().playSound(null, event.getPos(), SoundEvents.ANVIL_USE, SoundSource.BLOCKS, .4f, 1.5f);
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }
}
