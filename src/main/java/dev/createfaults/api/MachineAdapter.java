package dev.createfaults.api;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;

/** Register an adapter during common setup for machines that do not use Create's standard speed API. */
public interface MachineAdapter {
    boolean supports(SmartBlockEntity machine);
    boolean isWorking(SmartBlockEntity machine);
    double workUnits(SmartBlockEntity machine);
    /** Called on the logical server; adapters must synchronize their own custom processing state. */
    default void efficiencyChanged(SmartBlockEntity machine, double previous, double current) {}
}
