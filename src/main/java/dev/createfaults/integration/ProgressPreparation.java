package dev.createfaults.integration;

/** Implemented on the server's PlayerAdvancements. Never owns a player or an open file. */
public interface ProgressPreparation {
    void faults$prepareProgress();
    void faults$discardProgress();
    byte[] faults$progressBytes(java.nio.file.Path target) throws java.io.IOException;
}
