package com.sovereignrescue.api;

import org.springframework.stereotype.Service;
import java.util.*;
import static com.sovereignrescue.api.Models.*;

/**
 * Derives a recovery analysis directly from a run's recorded evidence, with no
 * model in the loop. Every statement it produces is a restatement of evidence
 * that is already in the ledger, and every claim carries the evidence IDs it was
 * derived from.
 *
 * <p>This deliberately never sets {@code source} to "ollama". The advisor
 * contract is that deterministic output is never presented as AI; the UI labels
 * this as rule-based analysis. It exists so that the recovery analysis is
 * available inside the sovereign boundary without depending on any model
 * service at all - which is the same independence the platform asks of the
 * workloads it assesses.
 */
@Service
public class DeterministicAnalyzer {

    public Advisor analyze(Workload workload, Run run) {
        List<Evidence> failed = run.evidence.stream().filter(e -> e.result().equals("FAIL")).toList();
        List<Evidence> unknown = run.evidence.stream().filter(e -> e.result().equals("UNKNOWN")).toList();
        List<Dependency> outside = workload.dependencies().stream()
                .filter(d -> !d.boundary().equals("internal")).toList();

        List<String> references = new ArrayList<>();
        failed.forEach(e -> references.add(e.id()));
        unknown.stream().limit(Math.max(0, 6 - references.size())).forEach(e -> references.add(e.id()));
        if (references.isEmpty() && !run.evidence.isEmpty()) references.add(run.evidence.getFirst().id());

        String rootCause = rootCause(run, failed, unknown, outside);

        List<String> failureChain = new ArrayList<>();
        failureChain.add("%s declares %s; %d are outside the sovereign boundary or unclassified."
                .formatted(workload.name(), count(workload.dependencies().size(), "dependency", "dependencies"), outside.size()));
        outside.stream().limit(5).forEach(d -> failureChain.add(
                "%s %s is %s: if it is unreachable during recovery, this path cannot be satisfied from inside the boundary."
                        .formatted(d.type(), d.name(), d.boundary())));
        failed.stream().limit(5).forEach(e -> failureChain.add(
                "%s recorded FAIL (%s): %s".formatted(e.requirement(), e.id(), sentence(e.observation()))));
        if (failed.isEmpty())
            failureChain.add("No requirement has been observed failing, because no failure has been exercised yet.");

        List<String> actions = new ArrayList<>();
        outside.stream().filter(d -> d.type().equals("image")).limit(3).forEach(d -> actions.add(
                "Mirror %s into an in-boundary registry and reference it by immutable digest, so a rebuild does not require the external registry."
                        .formatted(d.name())));
        outside.stream().filter(d -> d.type().equals("endpoint")).limit(3).forEach(d -> actions.add(
                "Classify %s: confirm whether it is reachable under exclusion, and record an in-boundary alternative or an accepted degradation."
                        .formatted(d.name())));
        outside.stream().filter(d -> d.type().equals("pvc")).limit(3).forEach(d -> actions.add(
                "Establish and test a restore path for %s; a declared volume is not a demonstrated restore."
                        .formatted(d.name())));
        if (!run.mode.equals("live")) actions.add(
                "Run an approved live validation on a non-production target. Simulation models a failure; it does not observe one, so it cannot raise readiness.");
        actions.add("Re-run validation after each change so the ledger records an observation rather than an intention.");

        List<String> retestPlan = List.of(
                "Re-establish a healthy baseline for %s in %s and confirm the current rollout is ready."
                        .formatted(workload.name(), workload.namespace()),
                "Apply the approved in-boundary image or configuration change to the target deployment only.",
                "Exercise the disruption again and record whether the workload recovers without reaching outside the boundary.",
                "Measure recovery duration against the declared RTO of %ds and record the result as evidence."
                        .formatted(workload.rtoSeconds()),
                "Restore the original image after the exercise, whether or not the retest passed.");

        return new Advisor("deterministic", rootCause, failureChain, businessImpact(workload, failed, outside),
                actions, references, retestPlan, riskReduction(failed, unknown, outside));
    }

    /** Evidence observations are free text and may or may not end in punctuation. */
    private String sentence(String text) {
        String trimmed = Objects.toString(text, "").trim();
        if (trimmed.isEmpty()) return "";
        return trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?") ? trimmed : trimmed + ".";
    }

    private String count(int value, String singular, String plural) {
        return value + " " + (value == 1 ? singular : plural);
    }

    private String rootCause(Run run, List<Evidence> failed, List<Evidence> unknown, List<Dependency> outside) {
        if (!failed.isEmpty()) {
            Evidence first = failed.getFirst();
            String basis = run.mode.equals("live")
                    ? "This was observed in the cluster."
                    : "This was modelled, not observed, so it is a hypothesis and not proof of failure.";
            return "\"%s\" is the first requirement recorded as failing: %s %s (evidence %s)"
                    .formatted(first.requirement(), sentence(first.observation()), basis, first.id());
        }
        if (!outside.isEmpty())
            return ("No requirement has failed yet, but %s of this workload's dependencies resolve outside the sovereign "
                    + "boundary or are unclassified. Recovery has not been exercised, so independence from them is unproven, "
                    + "not established.").formatted(count(outside.size(), "dependency", "dependencies"));
        return ("No failing requirement and no external dependency were recorded. %s unknown, so the "
                + "result is an absence of evidence rather than evidence of recoverability.")
                .formatted(count(unknown.size(), "requirement remains", "requirements remain"));
    }

    private String businessImpact(Workload workload, List<Evidence> failed, List<Dependency> outside) {
        String exposure = outside.isEmpty() ? "no external dependency is declared"
                : "%s external or unclassified".formatted(count(outside.size(), "dependency is", "dependencies are"));
        return ("%s is %s, owned by %s, with a declared RTO of %ds and RPO of %ds. Because %s declared and %s "
                + "recorded as failing, the recovery objective is currently an assertion rather than a demonstrated "
                + "capability. The business exposure is the gap between that assertion and the evidence.")
                .formatted(workload.name(), workload.criticality(), workload.owner(),
                        workload.rtoSeconds(), workload.rpoSeconds(), exposure,
                        count(failed.size(), "requirement is", "requirements are"));
    }

    private String riskReduction(List<Evidence> failed, List<Evidence> unknown, List<Dependency> outside) {
        return ("Qualitative only. Closing the %s would remove the currently "
                + "unproven recovery paths, and exercising a live recovery would convert %d unknown and %d failing "
                + "requirements into observations. No numeric score improvement is predicted here; the score changes "
                + "only when a run records the evidence.")
                .formatted(count(outside.size(), "external or unclassified dependency", "external or unclassified dependencies"),
                        unknown.size(), failed.size());
    }
}
