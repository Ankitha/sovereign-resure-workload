package com.sovereignrescue.clonerecovery.workflow;

import com.sovereignrescue.clonerecovery.exception.NoSuchRunException;
import com.sovereignrescue.clonerecovery.model.WorkflowRun;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory store of {@link WorkflowRun} aggregates, keyed by run id. A workflow run is
 * inherently multi-request (human approval steps happen out of band from the request that
 * needed them), so it must survive between REST calls without requiring a database for this
 * service to be useful standalone.
 */
@Repository
public class RunRepository {

    private final Map<String, WorkflowRun> runs = new ConcurrentHashMap<>();

    public WorkflowRun save(WorkflowRun run) {
        runs.put(run.getRunId(), run);
        return run;
    }

    public WorkflowRun get(String runId) {
        WorkflowRun run = runs.get(runId);
        if (run == null) {
            throw new NoSuchRunException(runId);
        }
        return run;
    }

    public Collection<WorkflowRun> all() {
        return List.copyOf(runs.values());
    }
}
