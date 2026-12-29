package dev.createfaults.gametest;

import dev.createfaults.furnace.FuelEffect;
import dev.createfaults.furnace.FurnaceFire;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;

import static dev.createfaults.api.Minerals.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class FurnaceFireGameTests {
    private static ItemStack coal(ResourceLocation companion, int points) {
        return MaterialPurity.set(new ItemStack(Items.COAL), 100 - points, Map.of(companion, points));
    }

    private static ItemStack ore(int count, int points) {
        return MaterialPurity.set(new ItemStack(Items.RAW_IRON, count), 100 - points, Map.of(COAL, points));
    }

    private static AbstractFurnaceBlockEntity furnace(GameTestHelper h, int x, boolean blast,
                                                       ItemStack input, ItemStack fuel) {
        var pos = new BlockPos(x, 2, 2);
        h.setBlock(pos, blast ? Blocks.BLAST_FURNACE : Blocks.FURNACE);
        AbstractFurnaceBlockEntity be = h.getBlockEntity(pos);
        be.setItem(0, input);
        be.setItem(1, fuel);
        return be;
    }

    private static CompoundTag tick(AbstractFurnaceBlockEntity be, int count) {
        var level = be.getLevel();
        for (int i = 0; i < count; i++)
            AbstractFurnaceBlockEntity.serverTick(level, be.getBlockPos(), be.getBlockState(), be);
        return be.saveWithoutMetadata(level.registryAccess());
    }

    private static void reload(GameTestHelper h, AbstractFurnaceBlockEntity be, CompoundTag saved) {
        be.loadWithComponents(saved.copy(), h.getLevel().registryAccess());
        h.assertTrue(tick(be, 0).equals(saved), "Furnace state changed on reload");
    }

    @GameTest(template = "empty")
    public static void assistedSmeltingKeepsOneRollAndNeverMergesDifferentGrades(GameTestHelper h) {
        for (boolean blast : new boolean[]{false, true}) {
            var be = furnace(h, blast ? 1 : 3, blast, ore(3, 20), new ItemStack(Items.CHARCOAL));
            int time = blast ? 90 : 180;
            var tag = tick(be, time - 1);
            h.assertTrue(tag.getInt("CookTimeTotal") == time && tag.getInt("CookTime") == time - 1
                && be.getItem(2).isEmpty(), "Wrong assisted duration or premature metal output");
            reload(h, be, tag);
            tick(be, 1);
            var product = be.getItem(2).copy();
            int carbon = MaterialPurity.share(product, COAL);
            h.assertTrue(product.is(Items.IRON_INGOT) && product.getCount() == 1 && carbon >= 9 && carbon <= 11
                && MaterialPurity.get(product) + carbon == 100, "Unexpected first assay");
            reload(h, be, tick(be, time / 2));
            tick(be, time + time / 2);
            h.assertTrue(be.getItem(0).isEmpty() && ItemStack.matches(be.getItem(2), product.copyWithCount(3)),
                "Batch changed assay across reload, blocked, or multiplied");
            be.setItem(0, ore(1, 30));
            tag = tick(be, time);
            h.assertTrue(ItemStack.matches(be.getItem(0), ore(1, 30)) && tag.getInt("CookTime") == 0
                && ItemStack.matches(be.getItem(2), product.copyWithCount(3)), "Wrong assay was merged or consumed");
            be.removeItemNoUpdate(2);
            tick(be, blast ? 85 : 170);
            h.assertTrue(be.getItem(0).isEmpty() && be.getItem(2).getCount() == 1
                && Math.abs(MaterialPurity.share(be.getItem(2), COAL) - 15) <= 1, "Could not resume after extraction");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void metalHeatIsBoundedAndDoesNotApplyToGlass(GameTestHelper h) {
        for (boolean blast : new boolean[]{false, true}) {
            var be = furnace(h, blast ? 1 : 3, blast, ore(2, 30), ore(1, 30));
            int base = blast ? 72 : 144;
            reload(h, be, tick(be, 59));
            var last = tick(be, base + base / 5 - 59);
            h.assertTrue(last.getInt("BurnTime") == 1 && last.getInt("CookTime") == (blast ? 1 : 2)
                && last.getCompound(FurnaceFire.KEY).getInt("Spent") == base / 5
                && be.getItem(1).isEmpty() && be.getItem(2).getCount() == 1 && be.getItem(0).getCount() == 1,
                "Metal heat exceeded budget or failed to complete a piece");
            h.assertTrue(tick(be, 1).getInt("BurnTime") == 0, "Iron heat carried to another fire");
        }
        var glass = furnace(h, 2, false, new ItemStack(Items.SAND), ore(1, 30));
        h.assertTrue(tick(glass, 145).getInt("BurnTime") == 0 && glass.getItem(2).isEmpty(),
            "Glass received the metal refund");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void redstoneCountsActualWorkAndStopsAtCompletion(GameTestHelper h) {
        var be = furnace(h, 2, false, ore(6, 30), coal(REDSTONE, 30));
        reload(h, be, tick(be, 9));
        var tenth = tick(be, 1);
        h.assertTrue(tenth.getInt("CookTime") == 11, "Redstone fraction lost on reload");
        // 170 work points take 155 ticks, with no overflow and retained fractional progress.
        var end = tick(be, 774);
        h.assertTrue(end.getInt("BurnTime") == 1 && be.getItem(2).getCount() == 5
            && be.getItem(0).getCount() == 1 && be.getItem(1).isEmpty()
            && end.getCompound(FurnaceFire.KEY).getInt("Spent") == 78, "Redstone crossed a recipe or fuel boundary");
        var blocked = furnace(h, 4, false, new ItemStack(Items.SAND), coal(REDSTONE, 30));
        tick(blocked, 9);
        blocked.setItem(2, new ItemStack(Items.GLASS, 64));
        var saved = tick(blocked, 70);
        h.assertTrue(saved.getInt("CookTime") == 0 && saved.getCompound(FurnaceFire.KEY).getInt("Spent") == 0
            && blocked.getItem(0).getCount() == 1 && blocked.getItem(2).getCount() == 64,
            "A blocked furnace earned work or consumed stock");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void idleHeatKeepsItsBudgetAcrossReloadAndNeverBorrowsFromNextFuel(GameTestHelper h) {
        var be = furnace(h, 2, false, new ItemStack(Items.SAND), coal(ZINC, 70));
        tick(be, 1);
        be.setItem(1, coal(DIAMOND, 70));
        be.removeItemNoUpdate(0);
        reload(h, be, tick(be, 71));
        var end = tick(be, 144);
        h.assertTrue(end.getInt("BurnTime") == 1 && end.getCompound(FurnaceFire.KEY).getInt("Spent") == 72
            && ItemStack.matches(be.getItem(1), coal(DIAMOND, 70)), "Idle heat budget reset or switched fuel");
        h.assertTrue(tick(be, 1).getInt("BurnTime") == 0 && be.getItem(2).isEmpty(), "Infinite idle heat");
        var broken = furnace(h, 3, false, new ItemStack(Items.SAND), coal(ZINC, 70));
        var save = tick(broken, 1);
        save.getCompound(FurnaceFire.KEY).remove("Spent");
        broken.loadWithComponents(save, h.getLevel().registryAccess());
        broken.removeItemNoUpdate(0);
        h.assertTrue(tick(broken, 144).getInt("BurnTime") == 0, "Incomplete record started a fresh budget");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void commonInsulationRestoresFractionAndStopsAtTenPercent(GameTestHelper h) {
        for (boolean blast : new boolean[]{false, true}) {
            var be = furnace(h, blast ? 1 : 3, blast, ore(1, 30), coal(blast ? GOLD : COPPER, 70));
            int base = blast ? 72 : 144;
            tick(be, 1);
            h.assertTrue(ItemStack.matches(be.removeItemNoUpdate(0), ore(1, 30)) && be.getItem(1).isEmpty(),
                "Expected one consumed fuel and one recoverable ore");
            be.setItem(1, coal(ZINC, 70)); // Must not replace the active 10% budget with zinc's 50%.
            var saved = tick(be, 19);
            var fire = saved.getCompound(FurnaceFire.KEY);
            h.assertTrue(fire.getString("Kind").equals("INSULATION") && fire.getInt("Base") == base
                && fire.getInt("Spent") == 4 && fire.getInt("Remainder") == 90
                && saved.getInt("BurnTime") == base - 15, "Wrong partial insulation credit");
            reload(h, be, saved);
            var next = tick(be, 1);
            h.assertTrue(next.getInt("BurnTime") == base - 15
                && next.getCompound(FurnaceFire.KEY).getInt("Spent") == 5
                && next.getCompound(FurnaceFire.KEY).getInt("Remainder") == 0,
                "Reload dropped or duplicated the next insulation refund");
            // Ignition, nineteen idle ticks, and one post-reload tick have elapsed.
            var last = tick(be, base + base / 10 - 21);
            h.assertTrue(last.getInt("BurnTime") == 1
                && last.getCompound(FurnaceFire.KEY).getInt("Spent") == base / 10,
                "Copper or gold insulation exceeded its cap");
            reload(h, be, last);
            var end = tick(be, 1);
            h.assertTrue(end.getInt("BurnTime") == 0 && !end.contains(FurnaceFire.KEY)
                && be.getItem(0).isEmpty() && be.getItem(2).isEmpty()
                && ItemStack.matches(be.getItem(1), coal(ZINC, 70)),
                "Expired insulation consumed queued fuel or created output");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void diamondFinishesOnlyBoundItemEvenWithMoreFuelQueued(GameTestHelper h) {
        var be = furnace(h, 1, false, new ItemStack(Items.SAND, 2), coal(DIAMOND, 70).copyWithCount(2));
        var saved = tick(be, 155);
        h.assertTrue(saved.getInt("BurnTime") == 46 && be.getItem(1).getCount() == 1,
            "Queued fuel prevented finishing or was charged early");
        reload(h, be, saved);
        tick(be, 45);
        h.assertTrue(be.getItem(0).getCount() == 1 && be.getItem(1).getCount() == 1
            && ItemStack.matches(be.getItem(2), new ItemStack(Items.GLASS)), "Diamond crossed an item boundary");
        var shortFire = furnace(h, 2, false, new ItemStack(Items.SAND), coal(DIAMOND, 80));
        h.assertTrue(tick(shortFire, 65).getInt("BurnTime") == 0 && shortFire.getItem(2).isEmpty(),
            "Finish effect triggered before 70 percent");
        var changed = furnace(h, 3, false, new ItemStack(Items.SAND), coal(DIAMOND, 70));
        tick(changed, 145);
        changed.setItem(0, new ItemStack(Items.COBBLESTONE));
        h.assertTrue(tick(changed, 1).getInt("BurnTime") == 0 && changed.getItem(2).isEmpty(),
            "Diamond heat carried across an input change");
        var blocked = furnace(h, 4, false, new ItemStack(Items.SAND), coal(DIAMOND, 70));
        tick(blocked, 145);
        blocked.setItem(2, new ItemStack(Items.GLASS, 64));
        h.assertTrue(tick(blocked, 1).getInt("BurnTime") == 0 && blocked.getItem(0).getCount() == 1,
            "Diamond heat survived output blockage");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fuelSelectionUsesOneEligibleCompanion(GameTestHelper h) {
        var unknown = ResourceLocation.parse("missing:future");
        var blend = MaterialPurity.set(new ItemStack(Items.COAL), 15, Map.of(IRON, 20, REDSTONE, 20, unknown, 45));
        h.assertTrue(FuelEffect.select(blend).equals(new FuelEffect(FuelEffect.Kind.IRON, 20))
            && FuelEffect.select(coal(REDSTONE, 9)).kind() == FuelEffect.Kind.NONE
            && FuelEffect.select(coal(unknown, 30)).kind() == FuelEffect.Kind.NONE
            && FuelEffect.select(coal(COPPER, 40)).equals(new FuelEffect(FuelEffect.Kind.INSULATION, 30)),
            "Unknown or minor ingredient produced heat or tie ordering changed");
        h.succeed();
    }
}
