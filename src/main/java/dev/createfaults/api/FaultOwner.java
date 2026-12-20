package dev.createfaults.api;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;

/** Virtual secondary axles share the real machine's state. */
public interface FaultOwner {
    SmartBlockEntity createFaults$owner();
}
