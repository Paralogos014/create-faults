package dev.createfaults.mixin.compat;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** Sable 2.0.6 can finish a queued tick after disassembly has retired its plot. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.ServerSubLevel", remap = false)
public abstract class SableSubLevelMixin {
    @WrapWithCondition(method = "tick", at = @At(value = "INVOKE",
        target = "Ldev/ryanhcode/sable/sublevel/plot/heat/SubLevelHeatMapManager;tick()V"))
    private boolean createFaults$skipRetiredPlotSplitting(@Coerce Object heatMap) {
        // Test here, after plot ticking and bounds updates: either can retire the body.
        // All normal ticking, removal, saving and splitting of live bodies still run upstream.
        return !((SableSubLevelAccessor) this).createFaults$isRemoved();
    }
}
