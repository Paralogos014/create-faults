package dev.createfaults.bag;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.*;
import java.util.function.Supplier;

/** Only immutable batch data travels inside the item. No live ItemStack, container capability or world-side index. */
public final class Bags {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CreateFaults.ID);
    private static final DeferredRegister.DataComponents DATA =
        DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, CreateFaults.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, CreateFaults.ID);
    private static final DeferredRegister<RecipeSerializer<?>> RECIPES =
        DeferredRegister.create(Registries.RECIPE_SERIALIZER, CreateFaults.ID);

    public static final DeferredItem<BagItem> SAMPLE = item("sample_bag", 256, 32);
    public static final DeferredItem<BagItem> REINFORCED = item("reinforced_sample_bag", 512, 48);
    public static final DeferredItem<BagItem> PRODUCT = item("product_bag", 512, 48);
    static final Supplier<MenuType<BagMenu>> MENU =
        MENUS.register("assay_bag", () -> IMenuTypeExtension.create(BagMenu::new));
    static final Supplier<RecipeSerializer<BagUpgrade>> UPGRADE =
        RECIPES.register("reinforce_bag", () -> new SimpleCraftingRecipeSerializer<>(BagUpgrade::new));
    private static final Supplier<DataComponentType<Contents>> CONTENTS = DATA.registerComponentType(
        "bag_contents", b -> b.persistent(Contents.CODEC).networkSynchronized(Contents.STREAM));
    private Bags() {}

    private static DeferredItem<BagItem> item(String id, int capacity, int limit) {
        return ITEMS.registerItem(id, p -> new BagItem(p, capacity, limit), new Item.Properties().stacksTo(1));
    }

    public static void register(IEventBus bus) {
        DATA.register(bus);
        ITEMS.register(bus);
        MENUS.register(bus);
        RECIPES.register(bus);
    }

    public static void display(CreativeModeTab.Output output) {
        output.accept(SAMPLE.get());
        output.accept(REINFORCED.get());
        output.accept(PRODUCT.get());
    }

    // A flat wire format prevents recursion through bundles, containers, custom hover events or other bags.
    // Only stacks whose complete patch can be represented losslessly are admitted.
    private record Batch(Item item, Optional<CustomData> data, Optional<String> name, int count, boolean locked) {
        static final Codec<Batch> CODEC = RecordCodecBuilder.create(i -> i.group(
            BuiltInRegistries.ITEM.byNameCodec().fieldOf("item").forGetter(Batch::item),
            CustomData.CODEC.optionalFieldOf("data").forGetter(Batch::data),
            Codec.string(0, 50).optionalFieldOf("name").forGetter(Batch::name),
            Codec.intRange(1, 512).fieldOf("count").forGetter(Batch::count),
            Codec.BOOL.optionalFieldOf("locked", false).forGetter(Batch::locked)
        ).apply(i, Batch::new));
        static final StreamCodec<RegistryFriendlyByteBuf, Batch> STREAM = StreamCodec.composite(
            ByteBufCodecs.registry(Registries.ITEM), Batch::item,
            ByteBufCodecs.optional(CustomData.STREAM_CODEC), Batch::data,
            ByteBufCodecs.optional(ByteBufCodecs.stringUtf8(50)), Batch::name,
            ByteBufCodecs.VAR_INT, Batch::count,
            ByteBufCodecs.BOOL, Batch::locked, Batch::new);

        static Batch sample(ItemStack stack) {
            for (var entry : stack.getComponentsPatch().entrySet()) {
                if (entry.getValue().isEmpty() || (entry.getKey() != DataComponents.CUSTOM_DATA
                    && entry.getKey() != DataComponents.CUSTOM_NAME)) return null;
            }
            var name = stack.get(DataComponents.CUSTOM_NAME);
            String text = name == null ? null : name.tryCollapseToString();
            if (name != null && (text == null || text.length() > 50)) return null;
            var data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null && !fits(data)) return null;
            return new Batch(stack.getItem(), Optional.ofNullable(data), Optional.ofNullable(text), 1, false);
        }

        @SuppressWarnings("deprecation")
        private static boolean fits(CustomData data) {
            return data.getUnsafe().sizeInBytes() <= 1024;
        }

        boolean sameMaterial(Batch other) {
            return item == other.item && data.equals(other.data) && name.equals(other.name);
        }

        Batch amount(int n) { return new Batch(item, data, name, n, locked); }

        ItemStack stack(int n) {
            var result = new ItemStack(item, n);
            data.ifPresent(value -> result.set(DataComponents.CUSTOM_DATA, value));
            name.ifPresent(value -> result.set(DataComponents.CUSTOM_NAME, Component.literal(value)));
            return result;
        }
    }

    private record Contents(List<Batch> batches, boolean auto, int total) {
        static final Contents EMPTY = new Contents(List.of(), true);
        static final Codec<Contents> CODEC = RecordCodecBuilder.<Contents>create(i -> i.group(
            Batch.CODEC.listOf(0, 48).fieldOf("batches").forGetter(Contents::batches),
            Codec.BOOL.optionalFieldOf("auto", true).forGetter(Contents::auto)
        ).apply(i, Contents::new)).validate(c -> c.valid() ? DataResult.success(c)
            : DataResult.error(() -> "Invalid mineral bag contents"));
        static final StreamCodec<RegistryFriendlyByteBuf, Contents> STREAM = StreamCodec.composite(
            Batch.STREAM.apply(ByteBufCodecs.list(48)), Contents::batches, ByteBufCodecs.BOOL, Contents::auto,
            (rows, auto) -> {
                var result = new Contents(rows, auto);
                if (!result.valid()) throw new io.netty.handler.codec.DecoderException("Invalid mineral bag contents");
                return result;
            });

        Contents(List<Batch> rows, boolean auto) {
            this(List.copyOf(rows), auto, sum(rows));
        }

        private static int sum(List<Batch> rows) {
            int count = 0;
            for (Batch b : rows) count += b.count;
            return count;
        }

        private boolean valid() {
            if (total > 512) return false;
            for (Batch b : batches)
                if (b.count < 1 || b.count > 512 || b.item == Items.AIR || b.item instanceof BagItem
                    || !b.data.map(Batch::fits).orElse(true)) return false;
            return true;
        }

        int find(Batch sample) {
            for (int i = 0; i < batches.size(); i++) if (batches.get(i).sameMaterial(sample)) return i;
            return -1;
        }
    }

    public static boolean isBag(ItemStack bag) { return bag.getCount() == 1 && bag.getItem() instanceof BagItem; }
    public static boolean isProduct(ItemStack bag) { return isBag(bag) && bag.is(PRODUCT.get()); }
    private static Contents read(ItemStack bag) {
        return isBag(bag) ? bag.getOrDefault(CONTENTS.get(), Contents.EMPTY) : Contents.EMPTY;
    }
    private static void write(ItemStack bag, Contents state) {
        if (state.auto && state.batches.isEmpty()) bag.remove(CONTENTS.get());
        else bag.set(CONTENTS.get(), state);
    }

    public static int total(ItemStack bag) { return read(bag).total; }
    public static int batchCount(ItemStack bag) { return read(bag).batches.size(); }
    public static boolean automatic(ItemStack bag) { return isBag(bag) && read(bag).auto; }

    public static boolean setAutomatic(ItemStack bag, boolean enabled) {
        if (!isBag(bag)) return false;
        var old = read(bag);
        write(bag, new Contents(old.batches, enabled));
        return true;
    }

    /** The stack is a detached one-item sample. Re-read indexes after fully removing a batch. */
    public record Lot(int index, ItemStack stack, int count, boolean locked) {}

    public static List<Lot> lots(ItemStack bag) {
        var batches = read(bag).batches;
        var result = new ArrayList<Lot>(batches.size());
        for (Batch b : batches) result.add(new Lot(result.size(), b.stack(1), b.count, b.locked));
        return List.copyOf(result);
    }

    public static boolean setLocked(ItemStack bag, int index, boolean locked) {
        var old = read(bag);
        if (index < 0 || index >= old.batches.size()) return false;
        var rows = new ArrayList<>(old.batches);
        var b = rows.get(index);
        rows.set(index, new Batch(b.item, b.data, b.name, b.count, locked));
        write(bag, new Contents(rows, old.auto));
        return true;
    }

    private static final int RAW = 1, PRODUCT_ONLY = 2, BOTH = RAW | PRODUCT_ONLY;

    private static int category(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        if (stack.is(CreateFaults.CHARGE.get())) return RAW;
        var form = Minerals.form(stack);
        if (form == null) return 0;
        return switch (form) {
            case RAW, ORE -> RAW;
            case PLATE -> PRODUCT_ONLY;
            case UNIT -> stack.is(Items.COAL) || stack.is(Items.REDSTONE) || stack.is(Items.LAPIS_LAZULI)
                || stack.is(Items.QUARTZ) || stack.is(Items.DIAMOND) || stack.is(Items.EMERALD) ? BOTH : PRODUCT_ONLY;
            case OTHER -> switch (BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()) {
                case "minecraft:gold_nugget", "minecraft:iron_nugget", "minecraft:netherite_scrap",
                     "create:andesite_alloy", "create:brass_ingot", "create:brass_nugget",
                     "create:copper_nugget", "create:zinc_nugget" -> PRODUCT_ONLY;
                case "create:raw_zinc_block" -> RAW;
                default -> 0;
            };
        };
    }

    private static Batch sample(ItemStack stack) {
        if (!stack.isStackable() || stack.hasCraftingRemainingItem() || !stack.canFitInsideContainerItems()
            || stack.getItem() instanceof BlockItem block && block.getBlock() instanceof EntityBlock) return null;
        return Batch.sample(stack);
    }

    /** Return only the unaccepted remainder. Never mutate offered; simulation never writes either stack. */
    public static ItemStack insert(ItemStack bag, ItemStack offered, boolean simulate) {
        if (!isBag(bag) || (category(offered) & (isProduct(bag) ? PRODUCT_ONLY : BOTH)) == 0) return offered;
        var sample = sample(offered);
        if (sample == null) return offered;
        var state = read(bag);
        int index = state.find(sample);
        var kind = (BagItem) bag.getItem();
        if (index < 0 && state.batches.size() >= kind.limit) return offered;
        int moved = Math.min(offered.getCount(), kind.capacity - state.total);
        if (moved <= 0) return offered;
        if (!simulate) {
            var rows = new ArrayList<>(state.batches);
            if (index < 0) rows.add(sample.amount(moved));
            else rows.set(index, rows.get(index).amount(rows.get(index).count + moved));
            write(bag, new Contents(rows, state.auto));
        }
        return offered.copyWithCount(offered.getCount() - moved);
    }

    /** Always one real stack at most. Locked lots have no extraction path until explicitly unlocked. */
    public static ItemStack extract(ItemStack bag, int index, int amount, boolean simulate) {
        var state = read(bag);
        if (index < 0 || index >= state.batches.size() || amount <= 0) return ItemStack.EMPTY;
        var b = state.batches.get(index);
        if (b.locked) return ItemStack.EMPTY;
        var result = b.stack(1);
        int moved = Math.min(Math.min(b.count, amount), result.getMaxStackSize());
        result.setCount(moved);
        if (!simulate) {
            var rows = new ArrayList<>(state.batches);
            if (moved == b.count) rows.remove(index);
            else rows.set(index, b.amount(b.count - moved));
            write(bag, new Contents(rows, state.auto));
        }
        return result;
    }

    /** Called inside vanilla playerTouch, after permissions and pickup delay, before normal inventory insertion. */
    public static int pickup(Inventory inventory, ItemStack offered) {
        int category = category(offered);
        if (category == 0 || inventory.player.isSpectator()) return 0;
        ItemStack selected = ItemStack.EMPTY;
        Batch sample = null;
        // Include the offhand without scanning armour. Only inspect batch lists for enabled bags.
        for (int i = -1; i < inventory.items.size(); i++) {
            var bag = i < 0 ? inventory.player.getOffhandItem() : inventory.items.get(i);
            if (!automatic(bag) || (category & (isProduct(bag) ? PRODUCT_ONLY : RAW)) == 0) continue;
            var state = read(bag);
            var kind = (BagItem) bag.getItem();
            if (state.total >= kind.capacity) continue;
            if (sample == null && (sample = sample(offered)) == null) return 0;
            if (state.find(sample) >= 0) {
                selected = bag;
                break;
            }
            if (selected.isEmpty() && state.batches.size() < kind.limit) selected = bag;
        }
        if (selected.isEmpty()) return 0;
        var remainder = insert(selected, offered, false);
        int moved = offered.getCount() - remainder.getCount();
        offered.shrink(moved);
        inventory.setChanged();
        return moved;
    }

    /** Server-only. Call only for the player's own inventory or an already authorised vanilla chest/barrel. */
    static int unload(ItemStack bag, Container target, int index, int max) {
        var state = read(bag);
        if (index < -1 || index >= state.batches.size() || max <= 0) return 0;
        int slots = target instanceof Inventory inv ? inv.items.size() : target.getContainerSize();
        int moved = 0;
        var remaining = new ArrayList<Batch>(state.batches.size());
        for (int i = 0; i < state.batches.size(); i++) {
            Batch b = state.batches.get(i);
            int left = b.count;
            if (!b.locked && (index < 0 || i == index) && moved < max) {
                var stack = b.stack(1);
                int limit = target.getMaxStackSize(stack);
                // Fill matching stacks before claiming another slot. No creative-mode overflow deletion.
                for (int pass = 0; pass < 2; pass++) {
                    for (int j = 0; j < slots && left > 0 && moved < max; j++) {
                        var current = target.getItem(j);
                        if (current.isEmpty() != (pass == 1) || !target.canPlaceItem(j, stack)
                            || !current.isEmpty() && !ItemStack.isSameItemSameComponents(current, stack)) continue;
                        int n = Math.min(Math.min(left, max - moved), limit - current.getCount());
                        if (n <= 0) continue;
                        target.setItem(j, stack.copyWithCount(current.getCount() + n));
                        moved += n;
                        left -= n;
                    }
                }
            }
            if (left > 0) remaining.add(left == b.count ? b : b.amount(left));
        }
        if (moved > 0) {
            write(bag, new Contents(remaining, state.auto));
            target.setChanged();
        }
        return moved;
    }
}
