package dev.createfaults.workstation;

import com.simibubi.create.api.stress.BlockStressValues;
import dev.createfaults.CreateFaults;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import java.util.function.Supplier;

public final class Workstations {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CreateFaults.ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CreateFaults.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU,CreateFaults.ID);
    public static final Supplier<MenuType<StationMenu>> MENU =
        MENUS.register("material_station", () -> IMenuTypeExtension.create(StationMenu::new));
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CreateFaults.ID);

    public static final DeferredBlock<MaterialStationBlock> PURIFIER = station("purifier", false);
    public static final DeferredBlock<MaterialStationBlock> BLENDER = station("blender", true);
    public static final DeferredItem<BlockItem> PURIFIER_ITEM = ITEMS.registerSimpleBlockItem(PURIFIER);
    public static final DeferredItem<BlockItem> BLENDER_ITEM = ITEMS.registerSimpleBlockItem(BLENDER);
    public static final Supplier<BlockEntityType<MaterialStationEntity>> STATION = ENTITIES.register("material_station",
        () -> BlockEntityType.Builder.of(MaterialStationEntity::new, PURIFIER.get(), BLENDER.get()).build(null));

    private Workstations() {}

    private static DeferredBlock<MaterialStationBlock> station(String id, boolean blend) {
        return BLOCKS.register(id, () -> new MaterialStationBlock(
            BlockBehaviour.Properties.of().strength(3.5f, 6).sound(SoundType.METAL)
                .requiresCorrectToolForDrops().noOcclusion(), blend));
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        MENUS.register(bus);
        ENTITIES.register(bus);
        bus.addListener((RegisterCapabilitiesEvent event) -> event.registerBlockEntity(
            Capabilities.ItemHandler.BLOCK, STATION.get(), (entity, side) -> entity.inventory()));
        bus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            BlockStressValues.IMPACTS.register(PURIFIER.get(), () -> 4);
            BlockStressValues.IMPACTS.register(BLENDER.get(), () -> 2);
        }));
    }
}
