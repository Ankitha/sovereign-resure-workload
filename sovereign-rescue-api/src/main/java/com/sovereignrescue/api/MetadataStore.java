package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import jakarta.annotation.PreDestroy;
import static com.sovereignrescue.api.Models.*;

@Component
public class MetadataStore {
    public static class State {
        public Map<String, StoredWorkload> workloads = new LinkedHashMap<>();
        public Map<String, Run> runs = new LinkedHashMap<>();
    }
    private final ObjectMapper mapper;
    private final Path path;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private State state;

    public MetadataStore(ObjectMapper mapper, RescueProperties properties) throws IOException {
        this.mapper = mapper;
        path = Path.of(properties.getMetadataPath()).toAbsolutePath().normalize();
        Files.createDirectories(path.getParent());
        lockChannel = FileChannel.open(path.resolveSibling(path.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        lock = lockChannel.tryLock();
        if (lock == null) throw new IOException("Metadata path is owned by another service instance");
        state = Files.exists(path) ? mapper.readValue(path.toFile(), State.class) : new State();
        for (Run run : state.runs.values()) {
            if (run.finishedAt == null) {
                run.status = "INTERRUPTED";
                run.phase = "MANUAL_RECONCILIATION_REQUIRED";
                run.finishedAt = java.time.Instant.now().toString();
                run.events.add(new Event(run.finishedAt, "error", "Service stopped during execution",
                        "For live runs reconcile the selected deployment before re-enabling execution; no recovery is claimed."));
            } else if ("ADVISOR_PENDING".equals(run.phase)) {
                run.phase = "ROLLBACK_FAILED".equals(run.status) ? "MANUAL_RECONCILIATION_REQUIRED" : "COMPLETE";
                run.events.add(new Event(java.time.Instant.now().toString(), "warning", "Advisor request interrupted",
                        "Service restarted before advisory completion; no advice or score change inferred."));
            }
        }
        for (String workloadId : new ArrayList<>(state.workloads.keySet())) updateInventory(state, workloadId);
        persist(state);
    }
    public synchronized List<Workload> workloads() {
        return state.workloads.values().stream().map(StoredWorkload::workload).toList();
    }
    public synchronized StoredWorkload workload(String id) {
        StoredWorkload found = state.workloads.get(id);
        if (found == null) throw new ApiException(404, "Workload not found");
        return found;
    }
    public synchronized List<Run> runs(String workloadId) {
        workload(workloadId);
        return state.runs.values().stream().filter(r -> workloadId.equals(r.workloadId)).map(this::copy).toList();
    }
    public synchronized Run run(String workloadId, String id) {
        workload(workloadId);
        Run run = state.runs.get(id);
        if (run == null || !workloadId.equals(run.workloadId)) throw new ApiException(404, "Run not found for workload");
        return copy(run);
    }
    public synchronized void save(StoredWorkload workload) {
        State next = mapper.convertValue(state, State.class);
        next.workloads.put(workload.workload().id(), workload);
        persist(next);
        state = next;
    }
    public synchronized void save(Run run) {
        State next = mapper.convertValue(state, State.class);
        next.runs.put(run.id, copy(run));
        updateInventory(next, run.workloadId);
        persist(next);
        state = next;
    }
    private void updateInventory(State next, String workloadId) {
        StoredWorkload workload = next.workloads.get(workloadId);
        if (workload != null) {
            Run latest = next.runs.values().stream().filter(r -> workloadId.equals(r.workloadId))
                    .max(Comparator.comparing(r -> r.startedAt == null ? java.time.Instant.MIN
                            : java.time.Instant.parse(r.startedAt))).orElse(null);
            if (latest == null) return;
            String status = latest.status;
            if ("RUNNING".equals(status)) status = "simulation".equals(latest.mode) ? "SIMULATION_RUNNING" : "LIVE_RUNNING";
            next.workloads.put(workloadId, new StoredWorkload(workload.workload().withStatus(status),
                    workload.selection(), workload.reference()));
        }
    }
    private Run copy(Run run) { return mapper.convertValue(run, Run.class); }
    private void persist(State next) {
        Path staging = path.resolveSibling(path.getFileName() + ".pending");
        try {
            byte[] bytes = mapper.writeValueAsBytes(next);
            try (FileChannel channel = FileChannel.open(staging, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            // Refuse non-atomic filesystems rather than silently weakening durability.
            atomicReplace(staging);
        } catch (IOException e) {
            ApiException failure = new ApiException(503, "Atomic metadata persistence failed; check configured metadata path");
            failure.initCause(e);
            throw failure;
        } finally {
            try { Files.deleteIfExists(staging); } catch (IOException ignored) { }
        }
    }
    private void atomicReplace(Path staging) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                Files.move(staging, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AccessDeniedException e) {
                // Windows scanners may briefly open a just-written destination without delete sharing.
                if (attempt >= 4) throw e;
                try { Thread.sleep(25L * (attempt + 1)); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Atomic persistence interrupted", interrupted);
                }
            }
        }
    }
    @PreDestroy
    public void close() throws IOException {
        if (lock.isValid()) lock.release();
        lockChannel.close();
    }
}
