package dev.createfaults.gametest;

import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.fan.processing.AllFanProcessingTypes;
import dev.createfaults.precision.MaterialPurity;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.COAL;
import static dev.createfaults.api.Minerals.IRON;
import static dev.createfaults.api.Minerals.REDSTONE;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class MixtureSmeltingGameTests {
    private static ItemStack coal(int iron) {
        return MaterialPurity.set(new ItemStack(Items.COAL), 100 - iron, Map.of(IRON, iron));
    }

    private static boolean hasRecipe(GameTestHelper h, boolean blast, ItemStack stack) {
        var level = h.getLevel();
        var input = new SingleRecipeInput(stack);
        var recipes = level.getRecipeManager();
        return blast ? recipes.getRecipeFor(RecipeType.BLASTING, input, level).isPresent()
            : recipes.getRecipeFor(RecipeType.SMELTING, input, level).isPresent();
    }

    @GameTest(template = "empty")
    public static void furnacesExtractOnlyTheActualIronShareAndCannotResmelt(GameTestHelper h) {
        var level = h.getLevel();
        for (boolean blast : List.of(false, true)) {
            var pos = new BlockPos(blast ? 2 : 4, 2, 2);
            h.setBlock(pos, blast ? Blocks.BLAST_FURNACE : Blocks.FURNACE);
            AbstractFurnaceBlockEntity furnace = h.getBlockEntity(pos);
            furnace.setItem(1, new ItemStack(Items.CHARCOAL));
            for (int iron : List.of(9, 50, 10)) {
                var feed = coal(iron);
                furnace.setItem(0, feed.copy());
                for (int i = 0; i < (blast ? 100 : 200); i++)
                    AbstractFurnaceBlockEntity.serverTick(level, furnace.getBlockPos(), furnace.getBlockState(), furnace);
                if (iron < 10) {
                    h.assertTrue(furnace.getItem(2).isEmpty() && ItemStack.matches(feed, furnace.getItem(0))
                        && furnace.getItem(1).is(Items.CHARCOAL), "Insufficient iron consumed ore or furnace fuel");
                    continue;
                }
                var output = furnace.removeItemNoUpdate(2);
                h.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(1).isEmpty()
                    && output.is(Items.IRON_INGOT) && output.getCount() == 1
                    && Math.abs(MaterialPurity.get(output) - (iron + 100) / 2) <= 1
                    && MaterialPurity.impurities(output).equals(Map.of(COAL, 100 - MaterialPurity.get(output)))
                    && !hasRecipe(h, blast, output),
                    "Coal became pure iron or produced a reusable smelting input");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oreExtractionHonoursTheMarkedPrimaryThreshold(GameTestHelper h) {
        for (boolean blast : List.of(false, true)) {
            for (var item : List.of(Items.RAW_IRON, Items.IRON_ORE, Items.DEEPSLATE_IRON_ORE, Items.RAW_GOLD,
                Items.RAW_COPPER, Items.DIAMOND_ORE, Items.COAL_ORE, Items.REDSTONE_ORE, Items.LAPIS_ORE,
                Items.NETHER_QUARTZ_ORE, AllItems.RAW_ZINC.asItem(), AllItems.CRUSHED_IRON.asItem())) {
                h.assertTrue(hasRecipe(h, blast, new ItemStack(item))
                    && hasRecipe(h, blast, MaterialPurity.set(new ItemStack(item), 10))
                    && !hasRecipe(h, blast, MaterialPurity.set(new ItemStack(item), 9)),
                    "Extraction threshold failed for " + item + " (blast=" + blast + ")");
            }
            h.assertTrue(!hasRecipe(h, blast, new ItemStack(Items.COAL))
                && !hasRecipe(h, blast, coal(9)) && !hasRecipe(h, blast, coal(100))
                && !hasRecipe(h, blast, MaterialPurity.set(new ItemStack(Items.COAL_BLOCK), 50, Map.of(IRON, 50))),
                "Unmarked coal, traces or compressed stock opened the smelting route");
        }
        var ore = MaterialPurity.set(new ItemStack(Items.COAL_ORE), 50, Map.of(IRON, 50));
        var input = new SingleRecipeInput(ore);
        var level = h.getLevel();
        var smelt = level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, input, level).orElseThrow();
        h.assertTrue(smelt.value().assemble(input, level.registryAccess()).is(Items.COAL),
            "Coal ore's existing smelting recipe was displaced");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void syncedCoalIngredientRejectsInvalidAssaysAndPaysNoExperience(GameTestHelper h) {
        var level = h.getLevel();
        var input = new SingleRecipeInput(coal(50));
        var recipes = level.getRecipeManager();
        var malformed = coal(50);
        CustomData.update(DataComponents.CUSTOM_DATA, malformed, tag -> tag.putInt(MaterialPurity.KEY, 51));
        for (AbstractCookingRecipe recipe : List.of(
            recipes.getRecipeFor(RecipeType.SMELTING, input, level).orElseThrow().value(),
            recipes.getRecipeFor(RecipeType.BLASTING, input, level).orElseThrow().value())) {
            h.assertTrue(recipe.getExperience() == 0 && !MaterialPurity.has(recipe.getResultItem(level.registryAccess())),
                "A repeatable conversion paid XP or mutated the shared recipe result");
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
            try {
                Ingredient.CONTENTS_STREAM_CODEC.encode(buffer, recipe.getIngredients().getFirst());
                var synced = Ingredient.CONTENTS_STREAM_CODEC.decode(buffer);
                h.assertTrue(!synced.isSimple() && synced.getItems().length > 0 && synced.test(coal(10))
                    && !synced.test(coal(9)) && !synced.test(malformed) && !synced.test(new ItemStack(Items.COAL)),
                    "Coal ingredient lost its assay check in transit");
            } finally { buffer.release(); }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void createBulkBlastingPreservesEveryComponent(GameTestHelper h) {
        var stack = MaterialPurity.set(new ItemStack(Items.COAL, 12), 42, Map.of(IRON, 37, REDSTONE, 9));
        var outputs = AllFanProcessingTypes.BLASTING.process(stack, h.getLevel());
        h.assertTrue(outputs.size() == 1 && outputs.getFirst().is(Items.IRON_INGOT)
            && outputs.getFirst().getCount() == 12 && Math.abs(MaterialPurity.get(outputs.getFirst()) - 58) <= 1
            && MaterialPurity.impurities(outputs.getFirst()).equals(Map.of(COAL, 79 - MaterialPurity.get(outputs.getFirst()), REDSTONE, 9)),
            "Create bulk blasting lost a companion, inert fraction, or item count");
        h.succeed();
    }
}
