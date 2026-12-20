package dev.createfaults.integration;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createfaults.api.FaultLinkedKinetics;

public final class KineticFaultController {
    private KineticFaultController() {}

    public static void changeConnection(KineticBlockEntity machine, boolean blocked) {
        changeOne(machine, blocked);
        if (machine instanceof FaultLinkedKinetics linked) {
            KineticBlockEntity extra = linked.createFaults$linkedKinetics();
            if (extra != null && extra != machine) changeOne(extra, blocked);
        }
    }

    private static void changeOne(KineticBlockEntity machine, boolean blocked) {
        if (machine.getLevel() == null || machine.getLevel().isClientSide) return;
        if (blocked) {
            // Preserve the old speed until downstream sources have been invalidated.
            machine.detachKinetics();
            machine.removeSource();
            machine.updateSpeed = false;
            if (machine instanceof GeneratingKineticBlockEntity generator) generator.reActivateSource = false;
        } else {
            machine.updateSpeed = true;
            if (machine instanceof GeneratingKineticBlockEntity generator) generator.reActivateSource = true;
        }
        machine.setChanged();
        machine.sendData();
    }
}
