package io.github.sovereignrescue.execution;

import io.github.sovereignrescue.model.Domain.*;

public final class NoOpScenarioActionAdapter implements ScenarioActionAdapter {
    @Override public String name() { return "no-op"; }
    @Override public boolean liveCapable() { return false; }
    @Override public boolean supports(ScenarioAction action) { return true; }

    @Override
    public AdapterResult preflight(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("Dry-run preflight accepted");
    }

    @Override
    public AdapterResult execute(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("No operation executed; action was planned only");
    }

    @Override
    public AdapterResult verify(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("No-op action plan verified");
    }

    @Override
    public AdapterResult rollback(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("No rollback required for no-op adapter");
    }
}
