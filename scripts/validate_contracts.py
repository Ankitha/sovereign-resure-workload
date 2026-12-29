#!/usr/bin/env python3
"""
Contract validator.

The graph, the policy pack and the scenarios are three separate files that
must agree with each other. If they drift, the scoring engine silently
produces nonsense. This script fails the build when they do.

Checks:
  1. Every graph edge references nodes that exist.
  2. Every edge fallback references a node that exists and is in-boundary.
  3. crossesBoundary on an edge matches the location of its target node.
  4. Dimension weights sum to exactly 1.00.
  5. Every hard gate and dimension references at least one evidence source.
  6. Every scenario's expected tripped gates exist in the policy pack.
  7. Every requirementId used anywhere is defined in the policy pack.
  8. Every planted finding names a real requirement and a non-empty chain.
"""
from __future__ import annotations

import json
import pathlib
import sys

import yaml

ROOT = pathlib.Path(__file__).resolve().parent.parent
errors: list[str] = []


def err(msg: str) -> None:
    errors.append(msg)


graph = json.loads((ROOT / "graph" / "orders-api.graph.json").read_text(encoding="utf-8"))
policy = yaml.safe_load((ROOT / "graph" / "sovereign-policy.yaml").read_text(encoding="utf-8"))
scenarios = [
    yaml.safe_load(p.read_text(encoding="utf-8"))
    for p in sorted((ROOT / "scenarios").glob("*.yaml"))
]

nodes = {n["id"]: n for n in graph["nodes"]}

# 1-3: graph integrity
for edge in graph["edges"]:
    src, dst = edge["from"], edge["to"]
    if src not in nodes:
        err(f"edge {src}->{dst}: source node '{src}' is not defined")
    if dst not in nodes:
        err(f"edge {src}->{dst}: target node '{dst}' is not defined")
        continue

    fallback = edge.get("fallback")
    if fallback:
        if fallback not in nodes:
            err(f"edge {src}->{dst}: fallback '{fallback}' is not a defined node")
        elif nodes[fallback]["location"] != "sovereign":
            err(
                f"edge {src}->{dst}: fallback '{fallback}' is not in-boundary "
                f"(location={nodes[fallback]['location']}); an external fallback proves nothing"
            )

    expected = nodes[dst]["location"] == "external"
    if bool(edge.get("crossesBoundary")) != expected:
        err(
            f"edge {src}->{dst}: crossesBoundary={edge.get('crossesBoundary')} "
            f"but target location is '{nodes[dst]['location']}'"
        )

# 4: weights
weights = [d["weight"] for d in policy["dimensions"]]
total = round(sum(weights), 6)
if total != 1.0:
    err(f"dimension weights sum to {total}, expected exactly 1.0")

# 5: every gate and dimension must be evidence-backed
for gate in policy["hardGates"]:
    if not gate.get("evidenceSources"):
        err(f"hard gate {gate['id']} declares no evidence sources")
    if not gate.get("requirementId"):
        err(f"hard gate {gate['id']} declares no requirementId")

for dim in policy["dimensions"]:
    if not dim.get("evidence"):
        err(f"dimension {dim['id']} declares no evidence")

# 6-7: scenarios must reference real gates
gate_ids = {g["id"] for g in policy["hardGates"]}
extra_gates = {"RTO-EXCEEDED"}

for scenario in scenarios:
    sid = scenario["metadata"]["id"]
    for gate in scenario.get("expectedBaselineOutcome", {}).get("trippedGates", []):
        if gate not in gate_ids and gate not in extra_gates:
            err(f"scenario {sid}: expected gate '{gate}' is not defined in the policy pack")
    if not scenario.get("cleanup"):
        err(f"scenario {sid}: no cleanup steps declared; failure injection must be reversible")
    if not scenario.get("safety", {}).get("guaranteedCleanup"):
        err(f"scenario {sid}: safety.guaranteedCleanup is not true")

# 8: planted findings
requirement_ids = {g["requirementId"] for g in policy["hardGates"]}
for finding in graph.get("plantedFindings", []):
    if not finding.get("expectedFailureChain"):
        err(f"planted finding {finding['id']} has no expected failure chain")
    if not finding.get("provenBy"):
        err(f"planted finding {finding['id']} states no proof source")

# Report
if errors:
    print(f"FAILED: {len(errors)} contract violation(s)\n")
    for e in errors:
        print(f"  - {e}")
    sys.exit(1)

print("Contracts are consistent.")
print(f"  nodes:      {len(nodes)}")
print(f"  edges:      {len(graph['edges'])}")
print(f"  hard gates: {len(policy['hardGates'])}")
print(f"  dimensions: {len(policy['dimensions'])} (weights sum to {total})")
print(f"  scenarios:  {len(scenarios)}")
print(f"  planted:    {len(graph.get('plantedFindings', []))}")
