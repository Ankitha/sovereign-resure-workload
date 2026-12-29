package io.github.sovereignrescue.execution;

import io.github.sovereignrescue.model.Domain.*;

public final class LogicalSimulationAdapter implements ScenarioActionAdapter {
    @Override public String name() { return "logical-simulation"; }
    @Override public boolean liveCapable() { return false; }
    @Override public boolean supports(ScenarioAction action) { return true; }

    @Override
    public AdapterResult preflight(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("Action is supported by immutable graph simulation");
    }

    @Override
    public AdapterResult execute(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("Logical disruption applied to projection only");
    }

    @Override
    public AdapterResult verify(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("Logical action projection completed");
    }

    @Override
    public AdapterResult rollback(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("Projection discarded; source graph was never mutated");
    }
}
