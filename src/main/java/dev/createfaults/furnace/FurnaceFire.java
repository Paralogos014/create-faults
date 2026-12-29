package dev.createfaults.furnace;

import dev.createfaults.CreateFaults;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.BlastingRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

import static dev.createfaults.furnace.FuelEffect.Kind;

/** Per-furnace state. The three real slots and vanilla BurnTime remain authoritative. */
public final class FurnaceFire {
    public static final String KEY = "CreateFaultsFire";
    private static final int UNSET = 2;
    private int variation = UNSET;
    private int base, spent, remainder;
    private FuelEffect effect = FuelEffect.NONE;
    private ResourceLocation finishing;
    private ItemStack boundInput = ItemStack.EMPTY;

    // Only fixed vanilla metal recipes can reuse an assembly result. Dynamic or external
    // recipes must be called on every probe, even if their input hasn't changed.
    private AbstractCookingRecipe cachedRecipe;
    private ItemStack cachedInput = ItemStack.EMPTY, cachedOutput = ItemStack.EMPTY;
    private int duration;
    private boolean metal;

    public boolean active() { return effect.kind() != Kind.NONE; }
    public boolean finishing() { return finishing != null; }
    public int duration() { return duration; }

    public void clearBatch() {
        variation = UNSET;
        cachedRecipe = null;
        cachedInput = cachedOutput = ItemStack.EMPTY;
        duration = 0;
        metal = false;
    }

    public ItemStack cached(AbstractCookingRecipe recipe, ItemStack input) {
        return recipe == cachedRecipe && ItemStack.isSameItemSameComponents(cachedInput, input)
            ? cachedOutput : null;
    }

    public ItemStack assemble(AbstractCookingRecipe recipe, ItemStack input, ItemStack output,
                              AbstractFurnaceBlockEntity furnace) {
        metal = Metallurgy.matches(input, output);
        duration = 0;
        cachedRecipe = null;
        if (!metal || recipe.getClass() != SmeltingRecipe.class && recipe.getClass() != BlastingRecipe.class)
            return output;
        duration = Metallurgy.cookTime(input, output, recipe.getCookingTime());
        if (MaterialPurity.hasTraces(input) || input.is(CreateFaults.CHARGE.get())) {
            // One roll per contiguous lot. A hopper gap while the result is still in the
            // output slot must not cause a new roll. Never advance the world's RNG on probes.
            if (variation == UNSET) {
                long seed = furnace.getLevel().getGameTime() ^ furnace.getBlockPos().asLong();
                variation = net.minecraft.util.RandomSource.create(seed).nextInt(3) - 1;
            }
            if (variation != 0) output = Metallurgy.smelt(input, output, variation);
        }
        cachedRecipe = recipe;
        cachedInput = input.copyWithCount(1);
        cachedOutput = output;
        return output;
    }

    public void ignite(ItemStack fuel, int ticks) {
        effect = ticks > 0 ? FuelEffect.select(fuel) : FuelEffect.NONE;
        base = ticks;
        spent = remainder = 0;
        finishing = null;
        boundInput = ItemStack.EMPTY;
    }

    public boolean mayFinish(ResourceLocation recipe, ItemStack input, int litTime, int progress, int total) {
        return finishing == null || finishing.equals(recipe) && ItemStack.isSameItemSameComponents(input, boundInput)
            && progress > 0 && litTime == total - progress;
    }

    private boolean credit() {
        if (spent >= effect.budget(base)) return false;
        remainder += effect.strength();
        if (remainder < effect.kind().period) return false;
        remainder -= effect.kind().period;
        spent++;
        return true;
    }

    /** Called only on the single successful progress check, never on output checks or burn(). */
    public int extraHeat(boolean working, ResourceLocation recipe, ItemStack input,
                         int litTime, int progress, int total) {
        return switch (effect.kind()) {
            case IRON -> working && metal && credit() ? 1 : 0;
            case ZINC, INSULATION -> !working && credit() ? 1 : 0;
            case DIAMOND -> {
                int gap = total - (progress + 1);
                if (!working || finishing != null || litTime != 1 || gap <= 0
                    || gap > effect.finishLimit(base, total) || recipe.toString().length() > 256) yield 0;
                finishing = recipe;
                boundInput = input.copyWithCount(1);
                spent = gap;
                yield gap;
            }
            default -> 0;
        };
    }

    public boolean rush() { return effect.kind() == Kind.REDSTONE && credit(); }

    public void save(CompoundTag tag, ItemStack input) {
        var state = new CompoundTag();
        if (variation != UNSET) state.putByte("Roll", (byte)variation);
        if (active() && tag.getInt("BurnTime") > 0) {
            if (finishing != null && !ItemStack.isSameItemSameComponents(boundInput, input)) {
                // The input was removed after our last tick. Unspent finishing heat is void.
                tag.putInt("BurnTime", 1); // vanilla consumes this before trying new fuel
            } else {
                state.putString("Kind", effect.kind().name());
                state.putInt("Strength", effect.strength());
                state.putInt("Base", base);
                state.putInt("Spent", spent);
                state.putInt("Remainder", remainder);
                if (finishing != null) state.putString("Finish", finishing.toString());
            }
        }
        if (!state.isEmpty()) tag.put(KEY, state);
    }

    /** Restore only complete, bounded records. A missing record never infers a bonus from slot 1. */
    public int load(CompoundTag tag, ItemStack input) {
        clearBatch();
        ignite(ItemStack.EMPTY, 0);
        var state = tag.getCompound(KEY);
        if (state.contains("Roll", Tag.TAG_BYTE) && Math.abs(state.getByte("Roll")) <= 1)
            variation = state.getByte("Roll");
        int left = tag.getInt("BurnTime");
        boolean finish = state.contains("Finish");
        int fallback = finish ? Math.min(1, left) : left;
        if (!FuelEffect.ENABLED || left <= 0 || !state.contains("Kind", Tag.TAG_STRING)) return fallback;
        for (String field : new String[]{"Base", "Strength", "Spent", "Remainder"})
            if (!state.contains(field, Tag.TAG_INT)) return fallback;
        int ticks = state.getInt("Base"), points = state.getInt("Strength");
        int used = state.getInt("Spent"), fraction = state.getInt("Remainder");
        if (points < 10 || points > 30 || ticks < left || ticks <= 0) return fallback;
        Kind kind;
        try { kind = Kind.valueOf(state.getString("Kind")); }
        catch (IllegalArgumentException ignored) { return fallback; }
        var candidate = new FuelEffect(kind, points);
        if (kind == Kind.NONE || used < 0 || used > candidate.budget(ticks)
            || fraction < 0 || fraction >= kind.period || finish != (kind == Kind.DIAMOND && used > 0))
            return fallback;
        if (finish) {
            var id = state.getString("Finish");
            int total = tag.getInt("CookTimeTotal"), progress = tag.getInt("CookTime");
            if (input.isEmpty() || id.length() > 256 || total <= 0 || progress <= 0
                || used > candidate.finishLimit(ticks, total) || left > used + 1 || total - progress != left - 1
                || (finishing = ResourceLocation.tryParse(id)) == null) return fallback;
            boundInput = input.copyWithCount(1);
        }
        effect = candidate;
        base = ticks;
        spent = used;
        remainder = fraction;
        return left;
    }
}
