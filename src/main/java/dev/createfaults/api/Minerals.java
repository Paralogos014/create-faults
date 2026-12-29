package dev.createfaults.api;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Common-side extension point. Register the same definitions on both sides during common setup,
 * before world loads. Names are stable mineral IDs, independent of item forms and registry order.
 */
public final class Minerals {
    private Minerals() {}
    public enum Form { ORE, UNIT, OTHER, PLATE, RAW }
    public record Assay(int purity, Map<ResourceLocation,Integer> impurities) {
        public Assay {
            impurities = Map.copyOf(impurities);
            int space = 100 - purity;
            if (purity < 0 || purity > 100) throw new IllegalArgumentException("Invalid grade");
            for (int amount : impurities.values()) {
                if (amount <= 0 || amount > space) throw new IllegalArgumentException("Invalid impurity share");
                space -= amount;
            }
        }
    }

    /** Per-mille change in maximum durability and robustness for each percentage point. */
    public record Profile(int target, int life, int toughness, List<ResourceLocation> companions) {
        public Profile {
            if (target < 1 || target > 100 || life < -5 || life > 5 || toughness < -5 || toughness > 5)
                throw new IllegalArgumentException("Out of range mineral profile");
            companions = List.copyOf(companions);
        }
    }
    private record Entry(ResourceLocation mineral, Form form) {}
    private static final Map<ResourceLocation, Profile> PROFILES = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Entry> ITEMS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, ResourceLocation> BLOCKS = new ConcurrentHashMap<>();
    public static final ResourceLocation IRON = vanilla("iron"), COPPER = vanilla("copper"), GOLD = vanilla("gold"),
        COAL = vanilla("coal"), REDSTONE = vanilla("redstone"), LAPIS = vanilla("lapis"), QUARTZ = vanilla("quartz"),
        DIAMOND = vanilla("diamond"), EMERALD = vanilla("emerald"), NETHERITE = vanilla("netherite"),
        ANDESITE = vanilla("andesite"), WOOD = vanilla("wood"), BRASS = create("brass"), ZINC = create("zinc"),
        ANDESITE_ALLOY = create("andesite_alloy");
    private static ResourceLocation vanilla(String name) { return ResourceLocation.withDefaultNamespace(name); }
    private static ResourceLocation create(String name) { return ResourceLocation.fromNamespaceAndPath("create", name); }

    public static void register(ResourceLocation mineral, Profile profile) {
        if (profile.companions().contains(mineral) || PROFILES.putIfAbsent(mineral, profile) != null)
            throw new IllegalArgumentException("Duplicate or self-referential mineral " + mineral);
    }
    public static void registerForm(ResourceLocation mineral, ResourceLocation item, Form form) {
        if (!PROFILES.containsKey(mineral)) throw new IllegalArgumentException("Unknown mineral " + mineral);
        var entry = new Entry(mineral, Objects.requireNonNull(form));
        var old = ITEMS.putIfAbsent(item, entry);
        if (old != null && !old.equals(entry)) throw new IllegalArgumentException("Conflicting mineral form " + item);
        if (form == Form.ORE) BLOCKS.put(item, mineral);
    }
    public static void addCompanion(ResourceLocation primary, ResourceLocation secondary) {
        if (primary.equals(secondary) || !PROFILES.containsKey(secondary)) throw new IllegalArgumentException("Invalid companion");
        PROFILES.compute(primary, (id, old) -> {
            if (old == null) throw new IllegalArgumentException("Unknown mineral " + primary);
            if (old.companions().contains(secondary)) return old;
            var list = new ArrayList<>(old.companions());
            list.add(secondary);
            list.sort(ResourceLocation::compareTo);
            return new Profile(old.target(), old.life(), old.toughness(), list);
        });
    }

    public static Profile profile(ResourceLocation mineral) { return PROFILES.get(mineral); }
    public static Component name(ResourceLocation mineral) {
        return Component.translatableWithFallback(mineral.toLanguageKey("mineral"), mineral.toString());
    }
    public static boolean isOre(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && BLOCKS.containsKey(id);
    }
    public static ResourceLocation family(Item item) {
        var id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return null;
        var entry = ITEMS.get(id);
        if (entry != null) return entry.mineral();
        var holder = BuiltInRegistries.ITEM.wrapAsHolder(item);
        return holder.is(ItemTags.LOGS) || holder.is(ItemTags.PLANKS) ? WOOD : null;
    }
    public static boolean isUnit(ItemStack stack) {
        return form(stack) == Form.UNIT;
    }
    public static Form form(ItemStack stack) {
        if (stack.isEmpty()) return null;
        var entry = ITEMS.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        return entry == null ? null : entry.form();
    }

    /** The first five samples differ in grade. The next five use a different companion. */
    public static Assay assay(ResourceLocation primary, int sample) {
        var profile = PROFILES.get(primary);
        int purity = 40 + 10 * Math.floorMod(sample, 5);
        if (profile == null || profile.companions().isEmpty()) return new Assay(purity, Map.of());
        var companions = profile.companions();
        var secondary = companions.get(Math.floorMod(Math.floorDiv(sample, 5), companions.size()));
        // One active companion. A 50/50 iron-coal seam can be used either way without blending.
        boolean ironCoal = primary.equals(IRON) && secondary.equals(COAL)
            || primary.equals(COAL) && secondary.equals(IRON);
        return new Assay(purity, Map.of(secondary, ironCoal && purity == 50 ? 50 : Math.min(30, 100 - purity)));
    }

    private static void define(ResourceLocation id, int life, int toughness, ResourceLocation... companions) {
        register(id, new Profile(id.equals(BRASS) || id.equals(WOOD) ? 70 : 100, life, toughness, List.of(companions)));
    }
    private static void forms(ResourceLocation mineral, Form form, String names) {
        for (String name : names.split(" ")) registerForm(mineral, ResourceLocation.parse(name), form);
    }
    static {
        define(IRON, 3, 1, REDSTONE, COPPER, COAL);
        define(COPPER, 4, -2, IRON, ZINC, REDSTONE, GOLD);
        define(GOLD, 3, -3, COPPER, QUARTZ, REDSTONE);
        define(ZINC, -2, 4, COPPER, IRON, COAL);
        define(COAL, -4, 2, IRON, REDSTONE);
        define(REDSTONE, -3, 3, IRON, QUARTZ, LAPIS);
        define(LAPIS, 2, -1, REDSTONE, IRON);
        define(QUARTZ, -2, 3, GOLD, REDSTONE);
        define(DIAMOND, 2, 3, COAL, IRON, LAPIS);
        define(EMERALD, 3, -1, QUARTZ, IRON);
        define(NETHERITE, 2, 2, GOLD, QUARTZ);
        define(ANDESITE, 0, 0);
        define(ANDESITE_ALLOY, 0, 0);
        define(BRASS, 0, 0);
        define(WOOD, 0, 0);

        forms(IRON, Form.ORE, "iron_ore deepslate_iron_ore raw_iron_block create:crimsite");
        forms(GOLD, Form.ORE, "gold_ore deepslate_gold_ore nether_gold_ore raw_gold_block create:ochrum");
        forms(COPPER, Form.ORE, "copper_ore deepslate_copper_ore raw_copper_block create:veridium");
        forms(ZINC, Form.ORE, "create:zinc_ore create:deepslate_zinc_ore create:asurine");
        forms(DIAMOND, Form.ORE, "diamond_ore deepslate_diamond_ore");
        forms(EMERALD, Form.ORE, "emerald_ore deepslate_emerald_ore");
        forms(LAPIS, Form.ORE, "lapis_ore deepslate_lapis_ore");
        forms(REDSTONE, Form.ORE, "redstone_ore deepslate_redstone_ore");
        forms(COAL, Form.ORE, "coal_ore deepslate_coal_ore");
        forms(QUARTZ, Form.ORE, "nether_quartz_ore");
        forms(NETHERITE, Form.ORE, "ancient_debris");

        forms(IRON, Form.UNIT, "iron_ingot");
        forms(GOLD, Form.UNIT, "gold_ingot");
        forms(COPPER, Form.UNIT, "copper_ingot");
        forms(ZINC, Form.UNIT, "create:zinc_ingot");
        forms(DIAMOND, Form.UNIT, "diamond");
        forms(EMERALD, Form.UNIT, "emerald");
        forms(LAPIS, Form.UNIT, "lapis_lazuli");
        forms(REDSTONE, Form.UNIT, "redstone");
        forms(COAL, Form.UNIT, "coal");
        forms(QUARTZ, Form.UNIT, "quartz");
        forms(NETHERITE, Form.UNIT, "netherite_ingot");

        forms(IRON, Form.PLATE, "create:iron_sheet");
        forms(GOLD, Form.PLATE, "create:golden_sheet");
        forms(COPPER, Form.PLATE, "create:copper_sheet");
        forms(BRASS, Form.PLATE, "create:brass_sheet");
        forms(IRON, Form.RAW, "raw_iron create:crushed_raw_iron");
        forms(GOLD, Form.RAW, "raw_gold create:crushed_raw_gold");
        forms(COPPER, Form.RAW, "raw_copper create:crushed_raw_copper");
        forms(ZINC, Form.RAW, "create:raw_zinc create:crushed_raw_zinc");
        forms(IRON, Form.OTHER, "iron_nugget iron_block");
        forms(GOLD, Form.OTHER, "gold_nugget gold_block");
        forms(COPPER, Form.OTHER, "copper_block exposed_copper weathered_copper oxidized_copper waxed_copper_block waxed_exposed_copper waxed_weathered_copper waxed_oxidized_copper create:copper_nugget create_faults:bearing_blank create_faults:precision_bushing");
        forms(ZINC, Form.OTHER, "create:raw_zinc_block create:zinc_nugget create:zinc_block");
        forms(ANDESITE_ALLOY, Form.OTHER, "create:andesite_alloy create:andesite_alloy_block");
        forms(BRASS, Form.OTHER, "create:brass_ingot create:brass_nugget create:brass_block");
        forms(ANDESITE, Form.OTHER, "andesite polished_andesite");
        forms(DIAMOND, Form.OTHER, "diamond_block");
        forms(EMERALD, Form.OTHER, "emerald_block");
        forms(LAPIS, Form.OTHER, "lapis_block");
        forms(REDSTONE, Form.OTHER, "redstone_block");
        forms(COAL, Form.OTHER, "coal_block");
        forms(QUARTZ, Form.OTHER, "quartz_block");
        forms(NETHERITE, Form.OTHER, "netherite_scrap netherite_block");
    }
}
