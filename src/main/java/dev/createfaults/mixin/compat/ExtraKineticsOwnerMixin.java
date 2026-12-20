package dev.createfaults.mixin.compat;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.api.FaultOwner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.util.extra_kinetics.ExtraKinetics$ExtraKineticsBlockEntity", remap = false)
public interface ExtraKineticsOwnerMixin extends FaultOwner {
    @Shadow(remap = false) KineticBlockEntity getParentBlockEntity();
    @Override default SmartBlockEntity createFaults$owner() { return getParentBlockEntity(); }
}
