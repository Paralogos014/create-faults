package dev.createfaults.mixin;

import dev.createfaults.integration.MachineItems;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
public abstract class MachineItemStackMixin {
    @Inject(method="isBarVisible",at=@At("HEAD"),cancellable=true)
    private void faults$bar(CallbackInfoReturnable<Boolean> cir) { if(MachineItems.hasBar((ItemStack)(Object)this)) cir.setReturnValue(true); }
    @Inject(method="getBarWidth",at=@At("HEAD"),cancellable=true)
    private void faults$width(CallbackInfoReturnable<Integer> cir) { if(MachineItems.hasBar((ItemStack)(Object)this)) cir.setReturnValue(MachineItems.barWidth((ItemStack)(Object)this)); }
    @Inject(method="getBarColor",at=@At("HEAD"),cancellable=true)
    private void faults$color(CallbackInfoReturnable<Integer> cir) { if(MachineItems.hasBar((ItemStack)(Object)this)) cir.setReturnValue(MachineItems.barColor((ItemStack)(Object)this)); }
    @Inject(method="inventoryTick",at=@At("HEAD"))
    private void faults$initialize(Level level,Entity entity,int slot,boolean selected,CallbackInfo ci) { if(!level.isClientSide) MachineItems.initialize((ItemStack)(Object)this); }
}
