package dev.createfaults.api;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.content.fluids.spout.SpoutBlockEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlockEntity;
import com.simibubi.create.content.fluids.drain.ItemDrainBlockEntity;
import com.simibubi.create.content.kinetics.steamEngine.SteamEngineBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class FaultApi {
    private static final List<MachineAdapter> ADAPTERS = new CopyOnWriteArrayList<>();
    private static final MachineAdapter KINETIC = new MachineAdapter() {
        public boolean supports(SmartBlockEntity machine) { return machine instanceof KineticBlockEntity; }
        public boolean isWorking(SmartBlockEntity machine) {
            if (((KineticBlockEntity) machine).getSpeed() != 0) return true;
            return machine instanceof FaultLinkedKinetics linked && linked.createFaults$linkedKinetics() != null
                && linked.createFaults$linkedKinetics().getSpeed() != 0;
        }
        public double workUnits(SmartBlockEntity machine) {
            float speed = Math.abs(((KineticBlockEntity) machine).getTheoreticalSpeed());
            if (machine instanceof FaultLinkedKinetics linked && linked.createFaults$linkedKinetics() != null)
                speed = Math.max(speed, Math.abs(linked.createFaults$linkedKinetics().getTheoreticalSpeed()));
            return Math.min(8, speed / 64.0);
        }
        public void efficiencyChanged(SmartBlockEntity machine, double previous, double current) {
            KineticBlockEntity kinetic = (KineticBlockEntity) machine;
            if (previous != current) {
                // Inform machine-specific processing behaviours without changing network ratios.
                float rawSpeed = kinetic.getTheoreticalSpeed();
                kinetic.onSpeedChanged((float) (rawSpeed * previous));
                if (kinetic.isSource() && kinetic.hasNetwork()) {
                    kinetic.getOrCreateNetwork().updateCapacityFor(kinetic, kinetic.calculateAddedStressCapacity());
                }
            }
        }
    };
    private static final MachineAdapter NON_KINETIC = new MachineAdapter() {
        public boolean supports(SmartBlockEntity machine) {
            return machine instanceof SpoutBlockEntity || machine instanceof BlazeBurnerBlockEntity
                || machine instanceof ItemDrainBlockEntity || machine instanceof SteamEngineBlockEntity
                || machine instanceof FaultWorkProvider
                || com.simibubi.create.api.behaviour.movement.MovementBehaviour.REGISTRY.get(machine.getBlockState()) != null;
        }
        public boolean isWorking(SmartBlockEntity machine) {
            if (machine instanceof SpoutBlockEntity spout) return spout.processingTicks >= 0;
            if (machine instanceof BlazeBurnerBlockEntity burner) return burner.getRemainingBurnTime() > 0 || burner.isCreative();
            if (machine instanceof ItemDrainBlockEntity drain) return !drain.getHeldItemStack().isEmpty();
            if (machine instanceof SteamEngineBlockEntity engine) return engine.isValid() && engine.getShaft() != null && engine.getShaft().getSpeed() != 0;
            return machine instanceof FaultWorkProvider provider && provider.createFaults$isWorking();
        }
        public double workUnits(SmartBlockEntity machine) { return 1; }
        public void efficiencyChanged(SmartBlockEntity machine, double previous, double current) {
            if (machine instanceof BlazeBurnerBlockEntity burner) burner.updateBlockState();
        }
    };

    private FaultApi() {}
    public static void registerAdapter(MachineAdapter adapter) {
        if (adapter == null) throw new IllegalArgumentException("Null adapter");
        ADAPTERS.add(adapter);
        dev.createfaults.integration.MachineItems.invalidateTypes();
    }
    public static MachineAdapter findAdapter(SmartBlockEntity machine) {
        for (MachineAdapter adapter : ADAPTERS) if (adapter.supports(machine)) return adapter;
        if (KINETIC.supports(machine)) return KINETIC;
        return NON_KINETIC.supports(machine) ? NON_KINETIC : null;
    }
    public static SmartBlockEntity owner(SmartBlockEntity machine) {
        if (machine instanceof FaultOwner secondary) {
            SmartBlockEntity owner = secondary.createFaults$owner();
            if (owner != null && owner != machine) return owner;
        }
        return machine;
    }
    public static boolean blocked(SmartBlockEntity machine) { return efficiency(machine) <= 0; }
    public static double efficiency(SmartBlockEntity machine) {
        FaultBehaviour behaviour = owner(machine).getBehaviour(FaultBehaviour.TYPE);
        return behaviour == null ? 1 : behaviour.efficiency();
    }
}
