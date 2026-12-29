package dev.createfaults.precision;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.FaultApi;
import dev.createfaults.core.PrecisionRules;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.List;
import java.util.function.Supplier;

public final class Precision {
    private static final String PART = "CreateFaultsPrecision";
    private static final String FIT = "CreateFaultsMaterialFit";
    private static final TagKey<Item> PARTS = tag("precision_parts");
    private static final TagKey<Item> BONUS = tag("extra_press_outputs");
    private static final TagKey<Item> PROCESSORS = tag("precision_processors");
    private static final ThreadLocal<SmartBlockEntity> TOOL = new ThreadLocal<>();
    private Precision() {}

    private static TagKey<Item> tag(String name) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, name));
    }

    public static <T> T withMachine(SmartBlockEntity machine, Supplier<T> action) {
        var previous=TOOL.get();
        TOOL.set(machine);
        try { return action.get(); }
        finally { if (previous==null) TOOL.remove(); else TOOL.set(previous); }
    }
    public static void withMachine(SmartBlockEntity machine, Runnable action) {
        withMachine(machine, () -> { action.run(); return null; });
    }

    public static int of(SmartBlockEntity machine) {
        var fault = FaultApi.owner(machine).getBehaviour(FaultBehaviour.TYPE);
        return fault == null ? PrecisionRules.STANDARD : fault.precision();
    }
    public static double speed(SmartBlockEntity machine) { return PrecisionRules.speed(of(machine)); }
    public static int reference(net.minecraft.world.level.block.Block block) {
        return block instanceof dev.createfaults.workstation.MaterialStationBlock ? 80 : PrecisionRules.STANDARD;
    }

    public static int of(ItemStack stack) {
        if (stack.isEmpty()) return -1;
        if (MachineItems.hasBar(stack)) {
            var state = MachineItems.snapshot(stack);
            if (!FaultBehaviour.validSnapshot(state)) return 0;
            return state.getInt("version")==1 ? PrecisionRules.STANDARD : state.getInt("precision");
        }
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY);
        if (!data.contains(PART)) return -1;
        var tag=data.copyTag();
        return tag.contains(PART,Tag.TAG_INT) ? Math.clamp(tag.getInt(PART),0,100) : 0;
    }

    private record Feed(int part, int bushing, double fit) {
        int precision(boolean machine) {
            var tool = TOOL.get();
            return PrecisionRules.manufacture(tool == null ? -1 : of(tool), part, bushing, fit < 0 ? .6 : fit, machine);
        }
    }

    private static int weakest(int current, int incoming) {
        return current < 0 ? incoming : Math.min(current, incoming);
    }

    private static Feed feed(List<ItemStack> inputs) { return feed(inputs, null); }

    private static Feed feed(List<ItemStack> inputs, ItemStack machine) {
        int part = -1, bushing = -1;
        double fit = -1;
        for (var input : inputs) {
            if (input.isEmpty()) continue;
            int p = of(input);
            if (p >= 0) part = weakest(part, p);
            if (input.is(CreateFaults.BUSHING.get())) bushing = weakest(bushing, Math.max(0, p));
            if (MaterialPurity.supports(input)) {
                var selected = machine == null ? null : ByproductIngredient.role(machine, input);
                double score = selected == null ? MaterialPurity.score(input) : MaterialPurity.impurities(input).get(selected) / 100d;
                fit = fit < 0 ? score : Math.min(fit, score);
            }
            // An assembly may spend multiple stages on depots with no raw feed in sight.
            if (input.has(AllDataComponents.SEQUENCED_ASSEMBLY)) {
                var tag = input.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                if (tag.contains(FIT)) {
                    double previous = tag.getDouble(FIT);
                    if (!(previous >= 0 && previous <= 1)) previous = 0;
                    fit = fit < 0 ? previous : Math.min(fit, previous);
                }
            }
        }
        return new Feed(part,bushing,fit);
    }

    public static int calculate(List<ItemStack> inputs, boolean machine) {
        return feed(inputs).precision(machine);
    }

    public static int machinePrecision(ItemStack output, List<ItemStack> inputs) {
        return feed(inputs, output).precision(true);
    }

    public static ItemStack part(ItemStack output, List<ItemStack> inputs) {
        if (AlloyPacking.applies(output, inputs)) return AlloyPacking.preserve(output, inputs);
        if (!output.is(PARTS) && !output.has(AllDataComponents.SEQUENCED_ASSEMBLY)) return output;
        var copy = output.copy();
        var feed = feed(inputs);
        var effects = MaterialPurity.supports(copy) ? StockEffects.NONE : StockEffects.combine(copy, inputs);
        CustomData.update(DataComponents.CUSTOM_DATA, copy, tag -> {
            effects.write(tag);
            tag.putInt(PART,feed.precision(false));
            if (copy.has(AllDataComponents.SEQUENCED_ASSEMBLY) && feed.fit >= 0) tag.putDouble(FIT,feed.fit);
            else tag.remove(FIT);
        });
        return copy;
    }

    public static void removeIntermediate(CompoundTag custom) {
        custom.remove(PART); custom.remove(FIT); StockEffects.NONE.write(custom);
    }

    /** Called only for completed pressing rolls, before Create merges stacks. */
    public static void awardPressOutput(List<ItemStack> results, List<ItemStack> inputs) {
        if (!(TOOL.get() instanceof MechanicalPressBlockEntity press) || press.getLevel()==null
            || press.getLevel().isClientSide || press.isVirtual() || FaultApi.blocked(press)
            || inputs.size()!=1 || results.size()!=1) return;
        var item=results.getFirst();
        if (!item.is(BONUS) || item.getCount()!=1 || item.getMaxStackSize()<2 || MachineItems.hasBar(item)
            || item.has(AllDataComponents.SEQUENCED_ASSEMBLY) || inputs.getFirst().has(AllDataComponents.SEQUENCED_ASSEMBLY)
            || item.is(inputs.getFirst().getItem())) return;
        int chance=PrecisionRules.bonusPercent(of(press));
        if (chance>0 && press.getLevel().random.nextInt(100)<chance) results.set(0,item.copyWithCount(2));
    }

    public static void describe(List<Component> lines, ItemStack stack, int p) {
        if (stack.is(AllBlocks.MECHANICAL_MIXER.asItem()))
            lines.add(Component.translatable("create_faults.precision.rough_mix").withStyle(ChatFormatting.GRAY));
        if (stack.is(CreateFaults.BUSHING.get()))
            lines.add(Component.translatable("create_faults.precision.bushing").withStyle(p>=73 ? ChatFormatting.GOLD : ChatFormatting.GRAY));
        if (p<0) return;
        lines.add(Component.translatable("create_faults.precision.value",p)
            .withStyle(p>=80 ? ChatFormatting.GOLD : p>=50 ? ChatFormatting.AQUA : ChatFormatting.GRAY));
        if (stack.is(PROCESSORS)) lines.add(Component.translatable("create_faults.precision.speed",
            Math.round(100*PrecisionRules.speed(p))).withStyle(ChatFormatting.GRAY));
        if (stack.is(AllBlocks.MECHANICAL_PRESS.asItem())) {
            int chance=PrecisionRules.bonusPercent(p);
            lines.add((chance>0 ? Component.translatable("create_faults.precision.bonus",chance)
                : Component.translatable("create_faults.precision.unlock",PrecisionRules.BONUS_START))
                .withStyle(chance>0 ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY));
        }
    }
}
