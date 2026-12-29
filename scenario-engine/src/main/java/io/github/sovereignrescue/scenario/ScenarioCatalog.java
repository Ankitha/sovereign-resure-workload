package io.github.sovereignrescue.scenario;

import io.github.sovereignrescue.model.Domain.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ScenarioCatalog {
    private ScenarioCatalog() {}

    public static Map<String, ScenarioDefinition> builtIns() {
        Map<String, ScenarioDefinition> catalog = new LinkedHashMap<>();
        add(catalog, single("external-isolation", "External network isolation",
                "Removes all cross-boundary network paths while preserving internal resources.",
                action("isolate-external-network", ActionType.EXTERNAL_NETWORK_LOSS, scope()),
                "Boundary-crossing edges are classified"));
        add(catalog, scenario("external-isolation-redeploy", "External isolation with redeploy",
                "Removes cross-boundary paths and the primary compute zone to test sovereign rebuild capability.",
                List.of(action("isolate", ActionType.EXTERNAL_NETWORK_LOSS, scope()),
                        new ScenarioAction("rebuild-compute", ActionType.ZONE_UNAVAILABLE,
                                types(NodeType.COMPUTE), Map.of("zone", "zone-1"))),
                List.of("Recovery compute is modeled"), List.of("Local rebuild inputs remain available")));
        add(catalog, single("registry-outage", "Artifact registry outage",
                "Removes all artifact registries to expose image pull and rebuild dependencies.",
                action("registry-down", ActionType.REGISTRY_UNAVAILABLE, scope()), "Artifact sources are modeled"));
        add(catalog, single("package-feed-outage", "Package feed outage",
                "Removes package feeds used during rebuild and patch operations.",
                action("feed-down", ActionType.PACKAGE_FEED_UNAVAILABLE, scope()), "Package feeds are modeled"));
        add(catalog, single("external-operator-loss", "External operator unavailable",
                "Removes external operators while retaining any authorized local operator.",
                action("operator-down", ActionType.OPERATOR_UNAVAILABLE, boundaries(BoundaryLocation.EXTERNAL)),
                "Operator locations are classified"));
        add(catalog, single("identity-outage", "Identity provider outage",
                "Removes all identity providers to reveal runtime and recovery authentication coupling.",
                action("identity-down", ActionType.IDENTITY_UNAVAILABLE, scope()), "Identity dependencies are modeled"));
        add(catalog, single("monitoring-blackout", "Monitoring blackout",
                "Removes telemetry services to evaluate isolated observability and recovery verification.",
                action("monitoring-down", ActionType.MONITORING_UNAVAILABLE, scope()), "Monitoring paths are modeled"));
        add(catalog, single("dns-outage", "DNS service outage",
                "Removes DNS and network resolution nodes from critical phases.",
                action("dns-down", ActionType.NODE_OUTAGE, types(NodeType.DNS_NETWORK)), "Resolution paths are modeled"));
        add(catalog, single("network-latency", "Network latency and degradation",
                "Degrades network nodes without declaring a complete outage.",
                new ScenarioAction("network-slow", ActionType.LATENCY_DEGRADATION,
                        types(NodeType.DNS_NETWORK), Map.of("latencyMs", 1500)), "Network nodes are modeled"));
        add(catalog, single("process-pod-failure", "Logical process or pod failure",
                "Removes compute targets to model process or pod loss without infrastructure mutation.",
                action("compute-target-down", ActionType.NODE_OUTAGE, types(NodeType.COMPUTE)),
                "Compute targets are modeled"));
        add(catalog, single("compute-zone-failure", "Compute zone failure",
                "Removes compute resources in zone-1 and tests modeled cross-zone fallback.",
                new ScenarioAction("zone-down", ActionType.ZONE_UNAVAILABLE,
                        types(NodeType.COMPUTE), Map.of("zone", "zone-1")), "Zone metadata is present"));
        add(catalog, single("datastore-outage-failover", "Datastore outage and fallback",
                "Removes primary datastore resources and evaluates declared replica fallback.",
                new ScenarioAction("datastore-down", ActionType.NODE_OUTAGE,
                        new ScopeSelector(Set.of(), Set.of(NodeType.DATASTORE), Set.of(), Set.of(),
                                null, Map.of("role", "primary")), Map.of()),
                "Primary and replica roles are modeled"));
        add(catalog, single("secret-key-unavailable", "Secret or key service unavailable",
                "Removes secrets and key services required by runtime and recovery.",
                action("keys-down", ActionType.NODE_OUTAGE, types(NodeType.SECRET_KEY)), "Key dependencies are modeled"));
        add(catalog, single("backup-restore-path-loss", "Backup restore path unavailable",
                "Removes backup resources to expose recovery paths without a restorable source.",
                action("backup-down", ActionType.NODE_OUTAGE, types(NodeType.BACKUP)), "Backup paths are modeled"));
        add(catalog, single("certificate-renewal-failure", "Certificate renewal failure",
                "Removes certificate resources during run and patch assessment.",
                action("certificate-down", ActionType.NODE_OUTAGE, types(NodeType.CERTIFICATE)),
                "Certificate dependencies are modeled"));
        add(catalog, scenario("critical-patch-isolated", "Critical patch during external isolation",
                "Combines external isolation with loss of external package feeds during patching.",
                List.of(action("isolate", ActionType.EXTERNAL_NETWORK_LOSS, scope()),
                        action("package-feed-down", ActionType.PACKAGE_FEED_UNAVAILABLE,
                                boundaries(BoundaryLocation.EXTERNAL))),
                List.of("Patch dependencies are modeled"), List.of("A local signed patch path is available")));
        add(catalog, single("critical-service-outage", "Critical service outage",
                "Removes critical application services to identify their downstream recovery blast radius.",
                action("service-down", ActionType.NODE_OUTAGE, types(NodeType.SERVICE)),
                "Critical services are identified"));
        add(catalog, single("datastore-latency", "Datastore latency degradation",
                "Degrades datastore nodes to evaluate sensitivity without declaring total data loss.",
                new ScenarioAction("datastore-slow", ActionType.LATENCY_DEGRADATION,
                        types(NodeType.DATASTORE), Map.of("latencyMs", 2000, "errorRatePercent", 5)),
                "Datastore dependencies are modeled"));
        add(catalog, single("external-api-loss", "External API loss",
                "Removes external APIs and verifies optional or store-and-forward behavior.",
                action("external-api-down", ActionType.NODE_OUTAGE, types(NodeType.EXTERNAL_API)),
                "External API dependencies are classified"));
        add(catalog, single("region-loss", "Entire sovereign region loss",
                "Removes resources in sovereign-east to expose regional concentration and recovery placement.",
                new ScenarioAction("region-down", ActionType.REGION_UNAVAILABLE, scope(),
                        Map.of("region", "sovereign-east")), "Region metadata is present"));
        add(catalog, single("internal-edge-loss", "Internal dependency connection loss",
                "Removes the internal secret-service connection while leaving both endpoints available.",
                action("internal-connection-down", ActionType.EDGE_OUTAGE,
                        edges("orders-keys-edge")), "The selected internal edge exists"));
        add(catalog, single("local-operator-loss", "Local operator unavailable",
                "Removes internal operators to test whether recovery depends on a single local team.",
                action("local-operator-down", ActionType.OPERATOR_UNAVAILABLE,
                        boundaries(BoundaryLocation.INTERNAL)), "Operator locations are classified"));
        add(catalog, scenario("identity-monitoring-compound", "Local identity loss and monitoring blackout",
                "Combines loss of internal identity with all monitoring to test blind authenticated recovery.",
                List.of(action("local-identity-down", ActionType.IDENTITY_UNAVAILABLE,
                                boundaries(BoundaryLocation.INTERNAL)),
                        action("monitoring-down", ActionType.MONITORING_UNAVAILABLE, scope())),
                List.of("Identity and telemetry paths are modeled"),
                List.of("Recovery can authenticate and verify progress through independent paths")));
        add(catalog, scenario("artifact-supply-chain-loss", "Registry and package feed loss",
                "Removes registries and package feeds simultaneously to test cached rebuild inputs.",
                List.of(action("registries-down", ActionType.REGISTRY_UNAVAILABLE, scope()),
                        action("feeds-down", ActionType.PACKAGE_FEED_UNAVAILABLE, scope())),
                List.of("Artifact and package sources are modeled"),
                List.of("Rebuild and patch paths identify all unavailable inputs")));
        add(catalog, scenario("data-recovery-double-loss", "Primary datastore and backup path loss",
                "Combines primary datastore loss with backup unavailability to test replica-only recovery.",
                List.of(new ScenarioAction("primary-datastore-down", ActionType.NODE_OUTAGE,
                                new ScopeSelector(Set.of(), Set.of(NodeType.DATASTORE), Set.of(), Set.of(),
                                        null, Map.of("role", "primary")), Map.of()),
                        action("backup-down", ActionType.NODE_OUTAGE, types(NodeType.BACKUP))),
                List.of("Datastore roles and backup paths are modeled"),
                List.of("Replica fallback and restore-path loss are reported separately")));
        add(catalog, scenario("key-certificate-compound", "Key service and certificate failure",
                "Combines secret/key unavailability with certificate loss during runtime and patching.",
                List.of(action("keys-down", ActionType.NODE_OUTAGE, types(NodeType.SECRET_KEY)),
                        action("certificate-down", ActionType.NODE_OUTAGE, types(NodeType.CERTIFICATE))),
                List.of("Key and certificate dependencies are modeled"),
                List.of("Security-dependent run and patch paths are reported")));
        return Map.copyOf(catalog);
    }

    private static ScenarioDefinition scenario(
            String id, String name, String description, List<ScenarioAction> actions,
            List<String> preconditions, List<String> successCriteria) {
        List<String> allPreconditions = new java.util.ArrayList<>(List.of(
                "Validated dependency graph", "Isolated clone or simulation view"));
        allPreconditions.addAll(preconditions);
        return new ScenarioDefinition("1.0", id, name, description,
                allPreconditions, actions, "PT15M", successCriteria,
                Map.of("rollback", "Discard projection and restore adapter-managed state"),
                SafetyClassification.LOGICAL_ONLY);
    }

    private static ScenarioDefinition single(
            String id, String name, String description, ScenarioAction action, String precondition) {
        return scenario(id, name, description, List.of(action), List.of(precondition),
                List.of("Affected recovery phases and failure chains are reported"));
    }

    private static ScenarioAction action(String id, ActionType type, ScopeSelector scope) {
        return new ScenarioAction(id, type, scope, Map.of());
    }

    private static ScopeSelector scope() {
        return new ScopeSelector(Set.of(), Set.of(), Set.of(), Set.of(), null, Map.of());
    }

    private static ScopeSelector types(NodeType... types) {
        return new ScopeSelector(Set.of(), Set.of(types), Set.of(), Set.of(), null, Map.of());
    }

    private static ScopeSelector boundaries(BoundaryLocation... boundaries) {
        return new ScopeSelector(Set.of(), Set.of(), Set.of(), Set.of(boundaries), null, Map.of());
    }

    private static ScopeSelector edges(String... edgeIds) {
        return new ScopeSelector(Set.of(), Set.of(), Set.of(edgeIds), Set.of(), null, Map.of());
    }

    private static void add(Map<String, ScenarioDefinition> catalog, ScenarioDefinition scenario) {
        catalog.put(scenario.id(), scenario);
    }
}
