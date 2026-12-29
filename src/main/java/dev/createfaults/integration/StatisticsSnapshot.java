package dev.createfaults.integration;

import java.nio.file.Path;

public interface StatisticsSnapshot {
    byte[] faults$statsBytes(Path target);
}
