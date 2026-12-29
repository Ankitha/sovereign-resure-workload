package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static com.sovereignrescue.api.Models.*;
import static org.assertj.core.api.Assertions.*;

class MetadataStoreTest {
    @Test void atomicPersistenceReloadIsolationAndInterruptedState() throws Exception {
        Path directory = Path.of("target", "test-data", UUID.randomUUID().toString());
        RescueProperties config = new RescueProperties();
        config.setMetadataPath(directory.resolve("metadata.json").toString());
        ObjectMapper mapper = new ObjectMapper();
        MetadataStore store = new MetadataStore(mapper, config);
        try {
            store.save(stored("one")); store.save(stored("two"));
            Run run = new Run();
            run.id = "run-one"; run.workloadId = "one"; run.status = "RUNNING";
            store.save(run);
            run.status = "MUTATED_WITHOUT_SAVE";
            assertThat(store.run("one", "run-one").status).isEqualTo("RUNNING");
            assertThatThrownBy(() -> store.run("two", "run-one")).isInstanceOf(ApiException.class)
                    .hasMessageContaining("not found");
            assertThat(store.runs("two")).isEmpty();
            assertThat(Files.exists(directory.resolve("metadata.json.pending"))).isFalse();
            mapper.readTree(directory.resolve("metadata.json").toFile());
        } finally { store.close(); }
        MetadataStore reloaded = new MetadataStore(mapper, config);
        try {
            assertThat(reloaded.workloads()).hasSize(2);
            assertThat(reloaded.run("one", "run-one").status).isEqualTo("INTERRUPTED");
            assertThat(reloaded.workload("one").workload().status()).isEqualTo("INTERRUPTED");
            assertThat(reloaded.run("one", "run-one").finishedAt).isNotBlank();
        } finally {
            reloaded.close();
            delete(directory);
        }
    }
    static StoredWorkload stored(String id) {
        return new StoredWorkload(new Workload(id, id, "lab", "lab-cluster", "owner", "test", "medium",
                30, 0, "yaml", List.of(), List.of(), "UNVALIDATED", "2026-09-11T00:00:00Z"),
                new Selection("demo", List.of("worker")), null);
    }
    @Test void inventoryTracksNewestRunWithoutLosingSimulationProvenance() throws Exception {
        Path directory = Path.of("target", "test-data", UUID.randomUUID().toString());
        RescueProperties config = new RescueProperties();
        config.setMetadataPath(directory.resolve("metadata.json").toString());
        MetadataStore store = new MetadataStore(new ObjectMapper(), config);
        try {
            store.save(stored("workload"));
            Run older = new Run();
            older.id = "older"; older.workloadId = "workload"; older.mode = "live";
            older.startedAt = "2026-09-11T00:00:00Z"; older.status = "RUNNING";
            store.save(older);
            assertThat(store.workload("workload").workload().status()).isEqualTo("LIVE_RUNNING");
            Run latest = new Run();
            latest.id = "latest"; latest.workloadId = "workload"; latest.mode = "simulation";
            latest.startedAt = "2026-09-11T00:00:00.001Z"; latest.status = "RUNNING";
            store.save(latest);
            assertThat(store.workload("workload").workload().status()).isEqualTo("SIMULATION_RUNNING");
            latest.status = "SIMULATED";
            store.save(latest);
            older.status = "FAILED";
            store.save(older);
            assertThat(store.workload("workload").workload().status()).isEqualTo("SIMULATED");
        } finally { store.close(); delete(directory); }
    }
    static void delete(Path directory) throws Exception {
        if (Files.exists(directory)) try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
