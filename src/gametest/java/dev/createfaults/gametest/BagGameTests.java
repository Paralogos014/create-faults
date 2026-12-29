package dev.createfaults.gametest;

import com.simibubi.create.AllItems;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.bag.BagMenu;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class BagGameTests {
    private static ItemStack iron(int coal, int count) {
        return MaterialPurity.set(new ItemStack(Items.IRON_INGOT, count), 100 - coal, Map.of(Minerals.COAL, coal));
    }

    private static void store(GameTestHelper h, ItemStack bag, ItemStack stack) {
        var before = stack.copy();
        h.assertTrue(Bags.insert(bag, stack, false).isEmpty(), "Unexpected bag rejection: " + stack);
        h.assertTrue(ItemStack.matches(stack, before), "Insertion mutated the offered stack");
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void bagExactLotsSurviveSaveWireAndUpgrade(GameTestHelper h) {
        var level = h.getLevel();
        var bag = Bags.SAMPLE.toStack();
        bag.set(DataComponents.CUSTOM_NAME, Component.literal("No. 17"));
        Bags.setAutomatic(bag, false);
        store(h, bag, new ItemStack(Items.RAW_IRON));
        store(h, bag, MaterialPurity.set(new ItemStack(Items.RAW_IRON), 60));
        store(h, bag, MaterialPurity.set(new ItemStack(Items.RAW_IRON), 60, Map.of(Minerals.COAL, 30)));
        var named = MaterialPurity.set(new ItemStack(Items.RAW_IRON), 60, Map.of(Minerals.REDSTONE, 30));
        named.set(DataComponents.CUSTOM_NAME, Component.literal("A"));
        CustomData.update(DataComponents.CUSTOM_DATA, named, t -> t.putInt("CreateFaultsPrecision", 71));
        store(h, bag, named.copyWithCount(64));
        store(h, bag, named.copyWithCount(36));
        Bags.setLocked(bag, 3, true);
        h.assertTrue(Bags.batchCount(bag) == 4 && Bags.total(bag) == 103, "Lost exact or untagged lots");
        var saved = ItemStack.parse(level.registryAccess(), bag.save(level.registryAccess())).orElseThrow();
        h.assertTrue(ItemStack.matches(saved, bag), "Bag save/load was not lossless");
        var grid = CraftingInput.of(2, 2, List.of(saved, AllItems.COPPER_SHEET.asStack(),
            AllItems.ANDESITE_ALLOY.asStack(), ItemStack.EMPTY));
        var recipes = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(recipes.size() == 1, "Upgrade ambiguous or missing");
        var recipe = recipes.getFirst().value();
        var output = recipe.assemble(grid, level.registryAccess());
        h.assertTrue(output.is(Bags.REINFORCED.get()) && !Bags.automatic(output)
            && ItemStack.matches(output, bag.transmuteCopy(Bags.REINFORCED.get()))
            && recipe.getRemainingItems(grid).stream().allMatch(ItemStack::isEmpty), "Upgrade lost or returned the old stock");
        h.assertTrue(Bags.extract(output, 3, 1, true).isEmpty() && Bags.extract(output, 3, 1, false).isEmpty(),
            "Upgrade bypassed the lock");
        Bags.setLocked(output, 3, false);
        h.assertTrue(ItemStack.matches(Bags.extract(output, 3, 999, false), named.copyWithCount(64))
            && ItemStack.matches(Bags.extract(output, 3, 999, false), named.copyWithCount(36))
            && Bags.total(output) == 3 && ItemStack.matches(saved, bag), "Extracted an oversized or changed stack");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void productBagBoundedPacketAndSimulatedStorage(GameTestHelper h) {
        var bag = Bags.PRODUCT.toStack();
        for (int i = 1; i <= 48; i++) store(h, bag, iron(i, 10));
        h.assertTrue(Bags.insert(bag, iron(49, 2), false).getCount() == 2, "Batch cap ignored");
        var untouched = bag.copy();
        h.assertTrue(Bags.insert(bag, iron(1, 64), true).getCount() == 32 && ItemStack.matches(bag, untouched),
            "Simulated partial insert changed stock");
        h.assertTrue(Bags.insert(bag, iron(1, 64), false).getCount() == 32 && Bags.total(bag) == 512,
            "Should still accept existing lots when out of batch slots");
        Bags.setLocked(bag, 47, true);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            ItemStack.STREAM_CODEC.encode(buffer, bag);
            int bytes = buffer.readableBytes();
            var decoded = ItemStack.STREAM_CODEC.decode(buffer);
            h.assertTrue(bytes < 8192 && !buffer.isReadable() && ItemStack.matches(decoded, bag),
                "Full 48-lot bag changed or exceeded 8 KiB (" + bytes + ")");
            CreateFaults.LOGGER.info("Bag GameTest: 48 exact grades, 512 items, {} bytes", bytes);
            var samples = Bags.lots(decoded);
            samples.getFirst().stack().setCount(37);
            h.assertTrue(Bags.extract(decoded, 47, 99, false).isEmpty(), "Lost lock on network round trip");
            Bags.setLocked(decoded, 47, false);
            for (int i = 47; i >= 0; i--) {
                var expected = iron(i + 1, i == 0 ? 42 : 10);
                h.assertTrue(ItemStack.matches(expected, Bags.extract(decoded, i, 64, true))
                    && ItemStack.matches(expected, Bags.extract(decoded, i, 64, false)), "Incorrect composition at " + i);
            }
            h.assertTrue(Bags.total(decoded) == 0 && Bags.total(bag) == 512, "Aliasing or quantity leak");
        } finally {
            buffer.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void bagsRejectNestedUnsupportedAndOversizedStacks(GameTestHelper h) {
        var bag = Bags.SAMPLE.toStack();
        var large = new ItemStack(Items.IRON_INGOT);
        CustomData.update(DataComponents.CUSTOM_DATA, large, t -> t.putByteArray("payload", new byte[2048]));
        var unusual = new ItemStack(Items.RAW_IRON);
        unusual.set(DataComponents.MAX_STACK_SIZE, 13);
        for (var denied : List.of(bag, Bags.PRODUCT.toStack(), new ItemStack(Items.SHULKER_BOX),
            new ItemStack(Items.BUCKET), large, unusual, new ItemStack(Items.FURNACE))) {
            h.assertTrue(ItemStack.matches(Bags.insert(bag, denied, false), denied) && Bags.total(bag) == 0,
                "Accepted or altered illegal input");
        }
        var product = Bags.PRODUCT.toStack();
        h.assertTrue(Bags.insert(product, new ItemStack(Items.RAW_IRON), false).getCount() == 1,
            "Product bag accepted unprocessed ore");
        store(h, bag, CreateFaults.CHARGE.toStack());
        for (int i = 1; i <= 31; i++) store(h, bag, iron(i, 1));
        h.assertTrue(Bags.insert(bag, iron(32, 1), false).getCount() == 1 && Bags.batchCount(bag) == 32,
            "Sample bag exceeded its batch limit");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void pickupHonoursOwnerDelayOnlyOneBagAndOverflow(GameTestHelper h) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var inventory = player.getInventory();
        var first = Bags.SAMPLE.toStack();
        var second = Bags.SAMPLE.toStack();
        inventory.setItem(0, first);
        inventory.setItem(1, second);
        var ore = MaterialPurity.set(new ItemStack(Items.RAW_IRON), 70, Map.of(Minerals.COAL, 30));
        for (int n : new int[]{64, 64, 64, 61}) store(h, second, ore.copyWithCount(n));
        var entity = new ItemEntity(h.getLevel(), 0, 0, 0, ore.copyWithCount(8));
        entity.setPickUpDelay(2);
        entity.playerTouch(player);
        entity.setNoPickUpDelay();
        entity.setTarget(UUID.randomUUID());
        entity.playerTouch(player);
        h.assertTrue(entity.getItem().getCount() == 8 && Bags.total(second) == 253, "Bypassed pickup checks");
        entity.setTarget(player.getUUID());
        entity.playerTouch(player);
        h.assertTrue(entity.isRemoved() && Bags.total(first) == 0 && Bags.total(second) == 256
            && ItemStack.matches(inventory.getItem(2), ore.copyWithCount(5)), "Existing-lot priority or overflow failed");
        for (int i = 2; i < inventory.items.size(); i++) inventory.setItem(i, new ItemStack(Items.STONE, 64));
        var extra = new ItemEntity(h.getLevel(), 0, 0, 0, ore.copyWithCount(6));
        Bags.setAutomatic(first, false);
        extra.playerTouch(player);
        h.assertTrue(!extra.isRemoved() && extra.getItem().getCount() == 6, "Disabled bag received items");
        Bags.setAutomatic(first, true);
        extra.playerTouch(player);
        h.assertTrue(extra.isRemoved() && Bags.total(first) == 6, "Full inventory blocked bag pickup");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void bagMenuRejectsStaleClicksAndFullInventory(GameTestHelper h) {
        var player = h.makeMockPlayer(GameType.CREATIVE);
        var inventory = player.getInventory();
        var bag = Bags.REINFORCED.toStack();
        inventory.setItem(0, bag);
        for (int i = 1; i < inventory.items.size(); i++) inventory.setItem(i, new ItemStack(Items.STONE, 64));
        store(h, bag, iron(10, 8));
        store(h, bag, iron(8, 5));
        var menu = new BagMenu(17, inventory, 0);
        int take = menu.rowCommand(0, 1);
        menu.clicked(1, 1, ClickType.THROW, player);
        menu.clickMenuButton(player, take);
        h.assertTrue(Bags.total(bag) == 13 && inventory.getItem(0) == bag, "Creative overflow or slot bypass");
        inventory.setItem(3, iron(10, 62));
        menu.clickMenuButton(player, take);
        h.assertTrue(ItemStack.matches(inventory.getItem(3), iron(10, 64)) && Bags.total(bag) == 11,
            "Partial withdrawal overfilled a stack");
        menu.incrementStateId();
        inventory.setItem(4, ItemStack.EMPTY);
        h.assertTrue(!menu.clickMenuButton(player, take) && Bags.total(bag) == 11, "Stale click reached a changed batch");
        menu.clickMenuButton(player, menu.rowCommand(0, 2));
        menu.clickMenuButton(player, menu.command(1));
        h.assertTrue(ItemStack.matches(inventory.getItem(4), iron(8, 5)) && Bags.total(bag) == 6,
            "Unload ignored lock");
        inventory.setItem(0, bag.copy());
        h.assertTrue(!menu.stillValid(player) && !menu.clickMenuButton(player, menu.command(2)),
            "Menu followed a substituted bag");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void bagUnloadToAlmostFullBarrelPreservesRemainder(GameTestHelper h) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.getAbilities().mayBuild = true;
        var position = new BlockPos(1, 2, 1);
        h.setBlock(position, Blocks.BARREL);
        var absolute = h.absolutePos(position);
        var box = (BarrelBlockEntity) h.getLevel().getBlockEntity(absolute);
        for (int i = 1; i < box.getContainerSize(); i++) box.setItem(i, new ItemStack(Items.STONE, 64));
        box.setItem(0, iron(7, 62));
        var bag = Bags.PRODUCT.toStack();
        store(h, bag, iron(6, 9));
        store(h, bag, iron(7, 9));
        player.setItemInHand(InteractionHand.MAIN_HAND, bag);
        player.setShiftKeyDown(true);
        player.setPos(Vec3.atCenterOf(absolute).add(0, 0, 1.5));
        var hit = new BlockHitResult(Vec3.atCenterOf(absolute), Direction.SOUTH, absolute, false);
        bag.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        h.assertTrue(ItemStack.matches(box.getItem(0), iron(7, 64))
            && ItemStack.matches(Bags.extract(bag, 1, 64, false), iron(7, 7))
            && ItemStack.matches(Bags.extract(bag, 0, 64, false), iron(6, 9)), "Barrel overflow merged, lost or duplicated a lot");
        h.succeed();
    }
}
