package com.sovereignrescue.orders.boundary;

import com.sovereignrescue.orders.boundary.SovereignProperties.Dependency;
import com.sovereignrescue.orders.disruption.DisruptionOverride;
import com.sovereignrescue.orders.disruption.DisruptionOverrideService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Probes every declared dependency and reports whether it is actually
 * reachable from inside the boundary right now.
 *
 * <p>This is the workload's single source of runtime truth about its own
 * external assumptions. A disruption (NetworkPolicy egress deny, DNS blackhole,
 * proxy rule, or a locally-injected {@link DisruptionOverride}) changes these
 * results without any code change, which is exactly what makes the workload
 * testable.
 */
@Service
public class DependencyProbeService {

    private static final Logger log = LoggerFactory.getLogger(DependencyProbeService.class);

    private final SovereignProperties properties;
    private final DataSource dataSource;
    private final DisruptionOverrideService disruptionOverrideService;

    public DependencyProbeService(SovereignProperties properties, DataSource dataSource,
                                  DisruptionOverrideService disruptionOverrideService) {
        this.properties = properties;
        this.dataSource = dataSource;
        this.disruptionOverrideService = disruptionOverrideService;
    }

    public List<ProbeResult> probeAll() {
        List<ProbeResult> results = new ArrayList<>();
        for (Dependency dependency : properties.getDependencies()) {
            results.add(probe(dependency));
        }
        return results;
    }

    public ProbeResult probe(Dependency dependency) {
        Optional<DisruptionOverride> override = disruptionOverrideService.find(dependency.getId());
        if (override.isPresent()) {
            return simulated(dependency, override.get());
        }

        Instant start = Instant.now();
        boolean reachable;
        String observation;

        try {
            if ("datastore".equals(dependency.getType()) && dependency.getEndpoint().isBlank()) {
                reachable = probeDatabase();
                observation = reachable ? "jdbc-connection-valid" : "jdbc-connection-failed";
            } else if (dependency.getEndpoint().isBlank()) {
                reachable = true;
                observation = "not-probeable-assumed-present";
            } else {
                int status = probeHttp(dependency.getEndpoint());
                // Any HTTP response proves the network path exists, even a 401
                // or 404. We are testing reachability of the boundary, not
                // authorization against the endpoint.
                reachable = status > 0;
                observation = reachable ? "http-" + status : "no-route-to-host";
            }
        } catch (Exception ex) {
            reachable = false;
            observation = classify(ex);
            log.debug("Probe failed for {}: {}", dependency.getId(), ex.toString());
        }

        long latency = Duration.between(start, Instant.now()).toMillis();

        return new ProbeResult(
                dependency.getId(),
                dependency.getDisplayName(),
                dependency.getType(),
                dependency.getLocation(),
                dependency.getEndpoint(),
                List.copyOf(dependency.getCriticalFor()),
                dependency.getFallback(),
                reachable,
                dependency.crossesBoundary(),
                observation,
                latency,
                Instant.now());
    }

    /**
     * Reports a locally-injected {@link DisruptionOverride} in place of a
     * real probe, prefixing the observation so it is unmistakably a
     * simulated result rather than a live one when read from evidence or the
     * API.
     */
    private ProbeResult simulated(Dependency dependency, DisruptionOverride override) {
        return new ProbeResult(
                dependency.getId(),
                dependency.getDisplayName(),
                dependency.getType(),
                dependency.getLocation(),
                dependency.getEndpoint(),
                List.copyOf(dependency.getCriticalFor()),
                dependency.getFallback(),
                override.reachable(),
                dependency.crossesBoundary(),
                "simulated:" + override.observation(),
                0,
                Instant.now());
    }

    private int probeHttp(String endpoint) throws IOException {
        URL url = URI.create(endpoint).toURL();
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(properties.getProbe().getTimeoutMs());
            connection.setReadTimeout(properties.getProbe().getTimeoutMs());
            connection.setInstanceFollowRedirects(false);
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    private boolean probeDatabase() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(properties.getProbe().getTimeoutMs() / 1000 + 1);
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Maps an exception to a stable, machine-readable observation string. The
     * scoring engine matches on these, so they must not be free text.
     */
    private String classify(Exception ex) {
        String name = ex.getClass().getSimpleName();
        return switch (name) {
            case "UnknownHostException" -> "dns-resolution-failed";
            case "SocketTimeoutException" -> "connect-timeout";
            case "ConnectException" -> "connection-refused";
            case "NoRouteToHostException" -> "no-route-to-host";
            case "SSLHandshakeException" -> "tls-handshake-failed";
            default -> "probe-error-" + name;
        };
    }
}
