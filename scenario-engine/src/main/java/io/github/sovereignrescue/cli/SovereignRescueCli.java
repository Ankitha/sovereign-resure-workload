package io.github.sovereignrescue.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.sovereignrescue.engine.DisruptionService;
import io.github.sovereignrescue.execution.LogicalSimulationAdapter;
import io.github.sovereignrescue.execution.NoOpScenarioActionAdapter;
import io.github.sovereignrescue.execution.KubernetesScenarioActionAdapter;
import io.github.sovereignrescue.execution.OfficialKubernetesClientFacade;
import io.github.sovereignrescue.execution.ScenarioActionAdapter;
import io.github.sovereignrescue.execution.ScenarioActionAdapter.ExecutionContext;
import io.github.sovereignrescue.io.DocumentMapper;
import io.github.sovereignrescue.model.Domain.*;
import io.github.sovereignrescue.scenario.ScenarioCatalog;
import io.github.sovereignrescue.validation.InputValidator;
import io.github.sovereignrescue.validation.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.util.Config;

public final class SovereignRescueCli {
    public static final int OK = 0;
    public static final int INPUT_ERROR = 2;
    public static final int SAFETY_ERROR = 3;
    public static final int RUNTIME_ERROR = 4;

    private final DocumentMapper mapper = new DocumentMapper();
    private final InputValidator validator = new InputValidator();

    public static void main(String[] args) {
        System.exit(new SovereignRescueCli().run(args));
    }

    public int run(String[] args) {
        if (args.length == 0 || "--help".equals(args[0]) || "help".equals(args[0])) {
            usage();
            return args.length == 0 ? INPUT_ERROR : OK;
        }
        try {
            return switch (args[0]) {
                case "validate" -> validate(options(args));
                case "simulate" -> simulate(options(args));
                case "plan" -> kubernetes(options(args), true);
                case "run" -> kubernetes(options(args), false);
                case "catalog" -> catalog(options(args));
                default -> {
                    System.err.println("Unknown command: " + args[0]);
                    usage();
                    yield INPUT_ERROR;
                }
            };
        } catch (ValidationException exception) {
            System.err.println("Validation failed:");
            exception.errors().forEach(error -> System.err.printf(
                    "  %s [%s]: %s%n", error.path(), error.code(), error.message()));
            return INPUT_ERROR;
        } catch (JsonProcessingException exception) {
            System.err.println("Malformed YAML/JSON: " + exception.getOriginalMessage());
            return INPUT_ERROR;
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("Input error: " + exception.getMessage());
            return INPUT_ERROR;
        } catch (IllegalStateException exception) {
            System.err.println("Safety/execution error: " + exception.getMessage());
            return SAFETY_ERROR;
        } catch (Exception exception) {
            System.err.println("Unexpected error: " + exception.getMessage());
            return RUNTIME_ERROR;
        }
    }

    private int validate(Map<String, String> options) throws IOException, ValidationException {
        Inputs inputs = load(options);
        validator.validateAll(inputs.graph(), inputs.policy(), inputs.scenario());
        System.out.println("Valid: graph, policy, and scenario conform to schema version 1.0.");
        return OK;
    }

    private int simulate(Map<String, String> options) throws IOException, ValidationException {
        Inputs inputs = load(options);
        validator.validateAll(inputs.graph(), inputs.policy(), inputs.scenario());
        if (options.containsKey("live")) {
            throw new IllegalStateException(
                    "No live-capable adapter is included. Use dry-run simulation.");
        }

        String runId = options.getOrDefault("run-id", UUID.randomUUID().toString());
        String adapterName = options.getOrDefault("adapter", "logical");
        ScenarioActionAdapter adapter = switch (adapterName) {
            case "logical" -> new LogicalSimulationAdapter();
            case "noop" -> new NoOpScenarioActionAdapter();
            default -> throw new IllegalArgumentException("Unknown adapter: " + adapterName);
        };
        ExecutionContext context = new ExecutionContext(runId,
                options.getOrDefault("environment", "simulation"), true,
                options.get("approval-token"), parseSet(options.get("allow-environments")),
                Duration.ofSeconds(parsePositiveLong(options.getOrDefault("timeout-seconds", "30"))),
                Map.of("invokedBy", "cli"));
        DisruptionResult report = new DisruptionService().simulate(
                runId, inputs.graph(), inputs.policy(), inputs.scenario(), adapter, context);
        Path output = requiredPath(options, "output");
        mapper.writeJson(output, report);
        System.out.printf("Disruption simulation complete: applicable=%s, eligible=%s, violations=%d, report: %s%n",
                report.applicability().applicable(), report.policySafety().eligible(),
                report.policySafety().violations().size(), output);
        boolean rejected = report.auditEvents().stream()
                .anyMatch(event -> event.type() == AuditEventType.REJECTED);
        return rejected ? SAFETY_ERROR : OK;
    }

    private int kubernetes(Map<String, String> options, boolean dryRun)
            throws IOException, ValidationException {
        Inputs inputs = load(options);
        validator.validateAll(inputs.graph(), inputs.policy(), inputs.scenario());
        requireExactTarget(options);
        if (!dryRun && !"LIVE_GUARDED".equals(options.get("approval"))) {
            throw new IllegalStateException("Live run requires --approval LIVE_GUARDED");
        }
        Duration timeout = Duration.ofSeconds(parsePositiveLong(
                options.getOrDefault("timeout-seconds", "30")));
        ApiClient apiClient = Config.defaultClient();
        requireRecoveryApiServer(apiClient);
        apiClient.setHttpClient(apiClient.getHttpClient().newBuilder()
                .callTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
                .readTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
                .writeTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
                .build());
        ScenarioActionAdapter adapter = new KubernetesScenarioActionAdapter(
                inputs.graph(), new OfficialKubernetesClientFacade(apiClient));
        String runId = options.getOrDefault("run-id", UUID.randomUUID().toString());
        ExecutionContext context = new ExecutionContext(
                runId, KubernetesScenarioActionAdapter.ENVIRONMENT, dryRun,
                dryRun ? null : options.get("approval"),
                Set.of(KubernetesScenarioActionAdapter.ENVIRONMENT), timeout,
                Map.of("invokedBy", "cli", "mode", dryRun ? "plan" : "live"));
        DisruptionResult report = new DisruptionService().simulate(
                runId, inputs.graph(), inputs.policy(), inputs.scenario(), adapter, context);
        Path output = requiredPath(options, "output");
        mapper.writeJson(output, report);
        boolean rejected = report.auditEvents().stream()
                .anyMatch(event -> event.type() == AuditEventType.REJECTED
                        || event.status() != OperationalStatus.SUCCESS);
        System.out.printf("Kubernetes %s complete: scenario=%s, report=%s%n",
                dryRun ? "dry-run plan" : "guarded run", inputs.scenario().id(), output);
        return rejected ? SAFETY_ERROR : OK;
    }

    private int catalog(Map<String, String> options) throws IOException {
        if (!options.containsKey("output")) {
            ScenarioCatalog.builtIns().values().stream()
                    .sorted(java.util.Comparator.comparing(ScenarioDefinition::id))
                    .forEach(scenario -> System.out.println(scenario.id() + "\t" + scenario.name()));
            return OK;
        }
        Path output = Path.of(options.get("output"));
        mapper.writeJson(output, ScenarioCatalog.builtIns());
        System.out.println("Wrote " + ScenarioCatalog.builtIns().size()
                + " scenarios to " + output);
        return OK;
    }

    private Inputs load(Map<String, String> options) throws IOException {
        DependencyGraph graph = mapper.read(requiredPath(options, "graph"), DependencyGraph.class);
        SovereignPolicy policy = mapper.read(requiredPath(options, "policy"), SovereignPolicy.class);
        String scenarioFile = options.get("scenario");
        String scenarioId = options.get("scenario-id");
        if ((scenarioFile == null) == (scenarioId == null)) {
            throw new IllegalArgumentException("Specify exactly one of --scenario or --scenario-id");
        }
        ScenarioDefinition scenario;
        if (scenarioFile != null) {
            scenario = mapper.read(Path.of(scenarioFile), ScenarioDefinition.class);
        } else {
            scenario = ScenarioCatalog.builtIns().get(scenarioId);
            if (scenario == null) throw new IllegalArgumentException("Unknown built-in scenario ID: " + scenarioId);
        }
        return new Inputs(graph, policy, scenario);
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 1; i < args.length; i++) {
            String item = args[i];
            if (!item.startsWith("--")) throw new IllegalArgumentException("Expected option, got: " + item);
            String key = item.substring(2);
            if (key.equals("live")) {
                result.put(key, "true");
            } else {
                if (++i >= args.length) throw new IllegalArgumentException("Missing value for --" + key);
                result.put(key, args[i]);
            }
        }
        return result;
    }

    private static Path requiredPath(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing --" + name);
        return Path.of(value);
    }

    private static Set<String> parseSet(String value) {
        return value == null || value.isBlank() ? Set.of()
                : Set.copyOf(Arrays.stream(value.split(",")).map(String::trim)
                .filter(item -> !item.isEmpty()).toList());
    }

    private static long parsePositiveLong(String value) {
        long parsed = Long.parseLong(value);
        if (parsed <= 0) throw new IllegalArgumentException("Timeout must be greater than zero");
        return parsed;
    }

    private static void requireExactTarget(Map<String, String> options) {
        requireExact(options, "subscription-id", KubernetesScenarioActionAdapter.SUBSCRIPTION_ID);
        requireExact(options, "tenant-id", KubernetesScenarioActionAdapter.TENANT_ID);
        requireExact(options, "cluster-resource-id",
                KubernetesScenarioActionAdapter.CLUSTER_RESOURCE_ID);
        requireExact(options, "namespace", KubernetesScenarioActionAdapter.NAMESPACE);
    }

    private static void requireRecoveryApiServer(ApiClient apiClient) {
        String host;
        try {
            host = URI.create(apiClient.getBasePath()).getHost();
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Kubernetes client API server is invalid");
        }
        if (!KubernetesScenarioActionAdapter.API_SERVER_HOST.equalsIgnoreCase(host)) {
            throw new IllegalStateException(
                    "Kubernetes client is not connected to the allowed recovery API server");
        }
    }

    private static void requireExact(Map<String, String> options, String name, String expected) {
        if (!expected.equals(options.get(name))) {
            throw new IllegalStateException("--" + name + " does not match the allowed recovery target");
        }
    }

    private static void usage() {
        System.out.println("""
                Sovereign Rescue Scenario Engine
                  validate --graph <file> --policy <file> (--scenario <file> | --scenario-id <id>)
                  simulate --graph <file> --policy <file> (--scenario <file> | --scenario-id <id>)
                           --output <report.json>
                           [--adapter logical|noop] [--environment <name>] [--timeout-seconds <n>]
                  plan --graph <file> --policy <file> --scenario <live-file> --output <report.json>
                       --subscription-id <id> --tenant-id <id> --cluster-resource-id <ARM-id>
                       --namespace sr-recovery [--timeout-seconds <n>]
                  run  --graph <file> --policy <file> --scenario <live-file> --output <report.json>
                       --subscription-id <id> --tenant-id <id> --cluster-resource-id <ARM-id>
                       --namespace sr-recovery --approval LIVE_GUARDED [--timeout-seconds <n>]
                  catalog [--output <catalog.json>]

                Exit codes: 0 success, 2 input/validation error, 3 safety error, 4 runtime error.
                Kubernetes live runs are guarded, allowlisted, verified, and always rolled back.
                """);
    }

    private record Inputs(
            DependencyGraph graph, SovereignPolicy policy, ScenarioDefinition scenario) {}
}
