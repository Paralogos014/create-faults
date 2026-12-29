package dev.createfaults.integration;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.api.FaultApi;
import dev.createfaults.data.FaultProfiles;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
import dev.createfaults.precision.StockEffects;
import dev.createfaults.core.PrecisionRules;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Item lifetime is authoritative NBT, separate from vanilla tool damage and anvil repair. */
public final class MachineItems {
    public static final String INHERITANCE = "CreateFaultsInheritance";
    private static final Map<Block, Optional<ResourceLocation>> TYPES = new ConcurrentHashMap<>();
    private static final ThreadLocal<List<ItemStack>> INPUTS = new ThreadLocal<>();
    private MachineItems() {}

    public static void invalidateTypes() { TYPES.clear(); }
    private static Block block(ItemStack stack) {
        if (stack.isEmpty()) return null;
        if (stack.is(AllItems.BELT_CONNECTOR.asItem())) return AllBlocks.BELT.get();
        return stack.getItem() instanceof BlockItem item ? item.getBlock() : null;
    }
    private static Optional<ResourceLocation> type(ItemStack stack) {
        var candidate=block(stack);
        if (candidate==null) return Optional.empty();
        return TYPES.computeIfAbsent(candidate, block -> {
            if (!(block instanceof EntityBlock factory)) return Optional.empty();
            var entity = factory.newBlockEntity(BlockPos.ZERO, block.defaultBlockState());
            if (!(entity instanceof SmartBlockEntity smart) || FaultApi.findAdapter(smart) == null) return Optional.empty();
            return Optional.of(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()));
        });
    }
    public static CompoundTag snapshot(ItemStack stack) {
        if (stack.isEmpty()) return new CompoundTag();
        return FaultBehaviour.savedSnapshot(stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag());
    }
    private static CompoundTag inherited(ItemStack stack) {
        var state = snapshot(stack);
        var extra = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (extra.contains(INHERITANCE)) {
            var parent = new CompoundTag(); parent.put(FaultBehaviour.KEY, extra.get(INHERITANCE).copy());
            state = BeltWear.weaker(state, FaultBehaviour.savedSnapshot(parent));
        }
        return state;
    }
    private static CompoundTag fresh(ItemStack output, int precision, StockEffects effects) {
        var block = block(output);
        var parent = output.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag();
        var quality = parent.getCompound(FaultBehaviour.QUALITY);
        FaultProfiles.Resolved r;
        try { r = FaultProfiles.resolve(block, optionalId(quality,"material"), optionalId(quality,"process")); }
        catch (IllegalArgumentException invalidQuality) { r = FaultProfiles.resolve(block, null, null); }
        var state = new CompoundTag();
        // A data pack may declare fixed-grade outputs. Ignore malformed overrides.
        if (quality.contains("precision",net.minecraft.nbt.Tag.TAG_ANY_NUMERIC)) {
            double fixed = quality.getDouble("precision");
            if (fixed >= 0 && fixed <= 100 && fixed == Math.rint(fixed)) precision = (int)fixed;
        }
        precision = Math.min(precision, effects.fraction());
        double maximum=Math.clamp(r.maximum()*PrecisionRules.lifetime(precision)*effects.lifetime(),1,1e12);
        double robustness=Math.clamp(r.robustness()*PrecisionRules.robustness(precision)*effects.robustness(),.01,1e6);
        effects.write(state);
        state.putInt("version",2); state.putInt("precision",precision);
        state.putDouble("maximum",maximum); state.putDouble("durability",maximum);
        state.putDouble("robustness",robustness); state.putBoolean("jammed",false); state.putInt("grace",0);
        state.putString("material",r.material().toString()); state.putString("process",r.process().toString());
        state.putString("scrap",r.scrap().toString()); state.putInt("scrap_count",effects.role()==null ? r.scrapCount() : 0);
        var p=r.policy(); var policy=new CompoundTag();
        policy.putDouble("passive",p.passivePerSecond()); policy.putDouble("working",p.workingPerSecond());
        policy.putDouble("critical",p.criticalRatio()); policy.putDouble("efficiency",p.minimumEfficiency());
        policy.putDouble("failure_min",p.minFailureRate()); policy.putDouble("failure_max",p.maxFailureRate());
        policy.putInt("grace",p.repairGraceTicks()); state.put("policy",policy);
        return state;
    }
    private static ResourceLocation optionalId(CompoundTag tag,String key) {
        String value=tag.getString(key); return value.isEmpty()?null:ResourceLocation.tryParse(value);
    }
    private static void store(ItemStack stack, ResourceLocation type, CompoundTag state) {
        var parent=stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA,CustomData.EMPTY).copyTag();
        parent.putString("id",type.toString()); parent.put(FaultBehaviour.KEY,state.copy());
        stack.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(parent));
    }
    /** Migration for untagged inventory/creative stacks; existing snapshots are never recalculated. */
    public static void initialize(ItemStack stack) {
        if (!snapshot(stack).isEmpty()) return;
        type(stack).ifPresent(id -> {
            if (FaultProfiles.machine(block(stack)).enabled()) store(stack,id,fresh(stack,Precision.reference(block(stack)),StockEffects.NONE));
        });
    }
    public static List<ItemStack> inputs(RecipeInput input) {
        var items=new ArrayList<ItemStack>();
        for(int i=0;i<input.size();i++) items.add(input.getItem(i).copyWithCount(1));
        return items;
    }
    public static ItemStack craft(ItemStack result, RecipeInput input) { return craft(result,inputs(input)); }
    // Cosmetic changes and the reversible auger swap do not constitute a new machine.
    private static boolean sameMachine(ItemStack result, ItemStack input) {
        var out = BuiltInRegistries.ITEM.getKey(result.getItem());
        var in = BuiltInRegistries.ITEM.getKey(input.getItem());
        if (!out.getNamespace().equals(in.getNamespace())) return false;
        if (out.getNamespace().equals("create"))
            return out.getPath().endsWith("_valve_handle") && in.getPath().endsWith("_valve_handle");
        if (!out.getNamespace().equals("simulated")) return false;
        if (out.getPath().endsWith("_portable_engine")) return in.getPath().endsWith("_portable_engine");
        return out.getPath().equals("auger_shaft") && in.getPath().equals("auger_cog")
            || out.getPath().equals("auger_cog") && in.getPath().equals("auger_shaft");
    }
    public static ItemStack craft(ItemStack result, List<ItemStack> inputs) {
        if (result==null || result.isEmpty()) return result;
        if (dev.createfaults.precision.BatchPacking.conflicts(result, inputs)) return ItemStack.EMPTY;
        result=MaterialPurity.transfer(result,inputs);
        var type=type(result);
        boolean intermediate=result.has(AllDataComponents.SEQUENCED_ASSEMBLY);
        if(type.isEmpty() && !intermediate) return Precision.part(result,inputs);
        if(type.isPresent() && !FaultProfiles.machine(block(result)).enabled()) return result;
        // Never mutate recipe templates or ingredients, including shift-click and recipe matching probes.
        var output=result.copy(); var weakest=inherited(output);
        for(var input:inputs) if(!input.isEmpty()) weakest=BeltWear.weaker(weakest,inherited(input));
        if(type.isEmpty()) {
            output=Precision.part(output,inputs);
            if(!weakest.isEmpty()) {
                var custom=output.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
                custom.put(INHERITANCE,weakest.copy()); output.set(DataComponents.CUSTOM_DATA,CustomData.of(custom));
            }
            return output;
        }
        if (!weakest.isEmpty() && output.getCount() == 1) {
            for (var input : inputs) {
                if (input.isEmpty() || !sameMachine(output,input)) continue;
                var state = snapshot(input);
                if (state.isEmpty() || !state.equals(weakest)) continue;
                store(output,type.get(),state);
                return output;
            }
        }
        var effects=dev.createfaults.precision.MaterialPreferences.apply(output,inputs);
        var state=fresh(output,Precision.machinePrecision(output,inputs),effects);
        if(!weakest.isEmpty()) {
            if(!FaultBehaviour.validSnapshot(weakest)) state=weakest.copy();
            else {
                state.putDouble("durability",state.getDouble("maximum") * (weakest.getDouble("durability") / weakest.getDouble("maximum")));
                state.putBoolean("jammed",weakest.getBoolean("jammed")); state.putInt("grace",weakest.getInt("grace"));
            }
        }
        store(output,type.get(),state);
        var custom=output.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        if(!custom.isEmpty()) {
            custom.remove(INHERITANCE);
            Precision.removeIntermediate(custom);
            if(custom.isEmpty()) output.remove(DataComponents.CUSTOM_DATA); else output.set(DataComponents.CUSTOM_DATA,CustomData.of(custom));
        }
        return output;
    }
    public static List<ItemStack> craftAll(List<ItemStack> results,List<ItemStack> inputs) {
        var crafted=new ArrayList<ItemStack>(results.size());
        for(var result:results) crafted.add(craft(result,inputs));
        return crafted;
    }
    /** Scope inputs before an upstream processor consumes them; nested deployer/recipe scopes combine. */
    public static <T> T withInputs(List<ItemStack> inputs,Supplier<T> action) {
        var previous=INPUTS.get(); var captured=new ArrayList<ItemStack>();
        if(previous!=null) captured.addAll(previous);
        for(var input:inputs) captured.add(input.copy());
        INPUTS.set(captured);
        try { return action.get(); } finally { if(previous==null) INPUTS.remove(); else INPUTS.set(previous); }
    }
    public static List<ItemStack> processResults(List<ItemStack> results) {
        return processResults(results,false);
    }
    public static List<ItemStack> processResults(List<ItemStack> results,boolean pressing) {
        var inputs=INPUTS.get();
        if(inputs==null) inputs=List.of();
        var crafted=craftAll(results,inputs);
        if(pressing) Precision.awardPressOutput(crafted,inputs);
        return crafted;
    }
    public static boolean hasBar(ItemStack stack) { return !stack.isEmpty() && stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA,CustomData.EMPTY).contains(FaultBehaviour.KEY); }
    public static int barWidth(ItemStack stack) {
        var state=snapshot(stack);
        return FaultBehaviour.validSnapshot(state)?(int)Math.round(13*state.getDouble("durability")/state.getDouble("maximum")):0;
    }
    public static int barColor(ItemStack stack) {
        var state=snapshot(stack);
        if(!FaultBehaviour.validSnapshot(state) || state.getBoolean("jammed")) return 0xD94747;
        double ratio=state.getDouble("durability")/state.getDouble("maximum");
        return ratio>=.5?0x63C174:ratio>.2?0xE2B64D:0xD97645;
    }
    public static void tooltip(ItemStack stack,List<Component> lines) {
        tooltip(stack, lines, false);
    }
    public static void tooltip(ItemStack stack, List<Component> lines, boolean advanced) {
        dev.createfaults.precision.MaterialPreferences.describe(stack, lines, advanced);
        var state=snapshot(stack);
        if(state.isEmpty()) {
            Precision.describe(lines,stack,Precision.of(stack));
            if(!MaterialPurity.supports(stack)) StockEffects.of(stack).describe(lines);
            return;
        }
        if(!FaultBehaviour.validSnapshot(state)) {lines.add(Component.translatable("create_faults.status.invalid_data").withStyle(ChatFormatting.RED));return;}
        double ratio=state.getDouble("durability")/state.getDouble("maximum");
        lines.add(Component.translatable("create_faults.item.durability",format(state.getDouble("durability")),format(state.getDouble("maximum")),format(ratio*100)).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("create_faults.goggles.robustness",format(state.getDouble("robustness"))).withStyle(ChatFormatting.GRAY));
        Precision.describe(lines,stack,Precision.of(stack));
        StockEffects.read(state).describe(lines);
        if(state.getBoolean("jammed")) lines.add(Component.translatable("create_faults.status.jammed").withStyle(ChatFormatting.RED));
    }
    private static String format(double value) { return String.format(Locale.ROOT,"%.1f",value); }
}
