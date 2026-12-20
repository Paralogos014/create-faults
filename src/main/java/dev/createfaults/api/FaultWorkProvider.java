package dev.createfaults.api;

/** Implemented by optional integrations without linking their classes into the base mod. */
public interface FaultWorkProvider {
    boolean createFaults$isWorking();
}
