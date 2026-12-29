package dev.createfaults.feeding;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import dev.createfaults.bag.Bags;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.Map;
import java.util.UUID;

import static dev.createfaults.api.Minerals.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class FeedingGameTests {
    private static final String PICK = "minecraft:iron_pickaxe";
    private static final Feeding.Request REQUEST = new Feeding.Request(1, 4, PICK, false, false);

    private static ServerPlayer workbench(GameTestHelper h) {
        var player = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "FeedTest"));
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, Blocks.CRAFTING_TABLE);
        var at = h.absolutePos(pos);
        player.setPos(at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5);
        player.containerMenu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(h.getLevel(), at));
        return player;
    }

    private static void store(GameTestHelper h, ItemStack bag, ItemStack stack) {
        h.assertTrue(Bags.insert(bag, stack, false).isEmpty(), "Bag rejected test stock");
    }

    private static ItemStack ingot(int purity, int count) {
        return MaterialPurity.set(new ItemStack(Items.IRON_INGOT, count), purity, Map.of(REDSTONE, 100 - purity));
    }

    private static FeedPlan resolve(ServerPlayer player, String id, boolean alternate, boolean steel) {
        return FeedPlan.resolve(player, ResourceLocation.parse(id), new FeedPlan.Options(alternate, steel));
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void mixedBatchesFillOnceWithExactComponentsAndNoReplay(GameTestHelper h) {
        var player = workbench(h);
        var menu = (CraftingMenu) player.containerMenu;
        var inv = player.getInventory();
        var bag = Bags.PRODUCT.toStack();
        var named = ingot(50, 1);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("lot 23"));
        store(h, bag, ingot(40, 1));
        store(h, bag, named);
        store(h, bag, ingot(60, 2));
        store(h, bag, ingot(80, 64));
        store(h, bag, ingot(80, 7));
        Bags.setLocked(bag, 0, true);
        inv.setItem(Inventory.SLOT_OFFHAND, bag);
        inv.setItem(1, new ItemStack(Items.STICK, 2));
        inv.setItem(2, ingot(70, 8));
        var preview = Feeding.preview(player, REQUEST);
        h.assertTrue(preview != null && preview.output().is(Items.IRON_PICKAXE) && preview.minimum() == 50
            && Bags.total(bag) == 75 && Feeding.empty(menu), "Preview spent materials or picked locked stock");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            Feeding.Preview.CODEC.encode(buf, preview);
            var decoded = Feeding.Preview.CODEC.decode(buf);
            h.assertTrue(decoded.grid().size() == 9 && ItemStack.matches(decoded.output(), preview.output())
                && decoded.grid().stream().anyMatch(s -> ItemStack.matches(s, named)), "Preview payload lost components");
        } finally { buf.release(); }
        var confirm = new Feeding.Confirm(1, preview.token());
        h.assertTrue(Feeding.preview(player, REQUEST) == null, "Same-tick request bypassed cooldown");
        h.assertTrue(Feeding.confirm(player, confirm), "Valid preview failed to commit");
        var left = Bags.lots(inv.getItem(Inventory.SLOT_OFFHAND));
        h.assertTrue(left.size() == 2 && left.getFirst().locked() && left.getLast().count() == 71
            && inv.getItem(2).getCount() == 8 && inv.getItem(1).isEmpty(), "Wrong amount or batch debited");
        for (int i = 0; i < 9; i++) h.assertTrue(ItemStack.matches(menu.getSlot(i + 1).getItem(), preview.grid().get(i)),
            "Grid differs from preview at " + i);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        h.assertTrue(Feeding.empty(menu) && inv.countItem(Items.IRON_PICKAXE) == 1
            && !Feeding.confirm(player, confirm), "Confirm replay or shift-click granted another craft");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void lockedChangedOrOccupiedWorkbenchCancelsWithoutAnyPartialDebit(GameTestHelper h) {
        for (int change = 0; change < 4; change++) {
            var player = workbench(h);
            var menu = (CraftingMenu) player.containerMenu;
            var inv = player.getInventory();
            var bag = Bags.SAMPLE.toStack();
            store(h, bag, ingot(60, 3));
            inv.setItem(0, bag);
            inv.setItem(1, new ItemStack(Items.STICK, 2));
            var preview = Feeding.preview(player, REQUEST);
            h.assertTrue(preview != null && preview.token() != 0, "Missing valid test preview");
            switch (change) {
                case 0 -> Bags.setLocked(bag, 0, true);
                case 1 -> menu.getSlot(6).set(new ItemStack(Items.DIRT));
                case 2 -> inv.getItem(1).shrink(1);
                case 3 -> menu.setCarried(new ItemStack(Items.DIRT));
            }
            h.assertTrue(!Feeding.confirm(player, new Feeding.Confirm(1, preview.token()))
                && Bags.total(inv.getItem(0)) == 3 && inv.getItem(1).getCount() == (change == 2 ? 1 : 2)
                && menu.getSlot(1).getItem().isEmpty() && menu.getSlot(0).getItem().isEmpty()
                && (change != 1 || menu.getSlot(6).getItem().is(Items.DIRT))
                && (change != 3 || menu.getCarried().is(Items.DIRT)), "Stale debit changed items " + change);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void steelAndCompanionAreOptInAndNativeStockWins(GameTestHelper h) {
        var player = workbench(h);
        var inv = player.getInventory();
        var bag = Bags.SAMPLE.toStack();
        store(h, bag, MaterialPurity.set(new ItemStack(Items.IRON_INGOT, 3), 90, Map.of(COAL, 10)));
        store(h, bag, MaterialPurity.set(new ItemStack(Items.COAL, 3), 50, Map.of(IRON, 50)));
        inv.setItem(0, bag);
        inv.setItem(1, new ItemStack(Items.STICK, 2));
        h.assertTrue(resolve(player, PICK, false, false) == null, "Used reserved steel or substitute");
        var steel = resolve(player, PICK, true, true);
        h.assertTrue(steel != null && steel.minimum == 90, "Substitute preferred over available primary stock");
        var preview = Feeding.preview(player, new Feeding.Request(1, 2, PICK, true, false));
        h.assertTrue(preview.minimum() == 50 && preview.output().is(Items.IRON_PICKAXE)
            && preview.output().getMaxDamage() == new ItemStack(Items.IRON_PICKAXE).getMaxDamage() / 2,
            "Byproduct preview disagrees with actual tool reduction");
        h.assertTrue(Feeding.confirm(player, new Feeding.Confirm(1, preview.token()))
            && Bags.total(inv.getItem(0)) == 3 && Bags.lots(inv.getItem(0)).getFirst().stack().is(Items.IRON_INGOT),
            "Consumed steel while using a companion");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void uniformStorageMaySpanBagsButNeverLaundersMixedComponents(GameTestHelper h) {
        var player = workbench(h);
        var inv = player.getInventory();
        var first = Bags.SAMPLE.toStack();
        var second = Bags.PRODUCT.toStack();
        store(h, first, ingot(40, 8));
        store(h, first, ingot(70, 5));
        store(h, second, ingot(70, 3));
        inv.setItem(0, first);
        inv.setItem(1, second);
        String id = "minecraft:iron_block";
        h.assertTrue(resolve(player, id, false, false) == null, "Packed non-identical ingots");
        store(h, second, ingot(70, 1));
        var preview = Feeding.preview(player, new Feeding.Request(1, 1, id, false, false));
        h.assertTrue(preview.output().is(Items.IRON_BLOCK) && preview.minimum() == 70
            && Feeding.confirm(player, new Feeding.Confirm(1, preview.token()))
            && Bags.total(inv.getItem(0)) == 8 && Bags.total(inv.getItem(1)) == 0,
            "Could not identify homogeneous stock in multiple bags");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void ambiguousSubstitutionRejectedAndMachinePreviewPreserved(GameTestHelper h) {
        var player = workbench(h);
        var inv = player.getInventory();
        var bag = Bags.SAMPLE.toStack();
        store(h, bag, MaterialPurity.set(new ItemStack(Items.COAL), 50, Map.of(IRON, 20, REDSTONE, 30)));
        inv.setItem(0, bag);
        inv.setItem(1, new ItemStack(Items.BLADE_POTTERY_SHERD));
        h.assertTrue(resolve(player, "mixture_fixture:choice_iron", true, false) == null && Bags.total(bag) == 1,
            "Ambiguous recipe accepted");
        Bags.setLocked(bag, 0, true);
        store(h, bag, ingot(70, 1));
        inv.setItem(1, AllBlocks.SHAFT.asStack());
        inv.setItem(2, AllBlocks.ANDESITE_CASING.asStack());
        String id = "create_faults:byproduct/clutch";
        h.assertTrue(resolve(player, id, false, false) == null, "Dedicated recipe bypassed opt-in");
        var preview = Feeding.preview(player, new Feeding.Request(1, 6, id, true, false));
        h.assertTrue(preview.minimum() == 30 && MachineItems.hasBar(preview.output())
            && Feeding.confirm(player, new Feeding.Confirm(1, preview.token()))
            && ItemStack.matches(preview.output(), player.containerMenu.getSlot(0).getItem())
            && Bags.total(inv.getItem(0)) == 1, "Machine quality or batch choice diverged");
        h.succeed();
    }
}
