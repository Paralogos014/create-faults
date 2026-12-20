package dev.createfaults.mixin.compat;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.api.FaultLinkedKinetics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.util.extra_kinetics.ExtraKinetics", remap = false)
public interface ExtraKineticsMixin extends FaultLinkedKinetics {
    @Shadow(remap = false) KineticBlockEntity getExtraKinetics();
    @Override default KineticBlockEntity createFaults$linkedKinetics() { return getExtraKinetics(); }
}
