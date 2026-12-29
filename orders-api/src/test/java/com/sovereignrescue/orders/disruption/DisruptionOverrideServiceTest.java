package com.sovereignrescue.orders.disruption;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DisruptionOverrideServiceTest {

    private final DisruptionOverrideService service = new DisruptionOverrideService();

    @Test
    void appliedOverrideIsFound() {
        service.apply("identity-provider", false, "simulated-network-policy-block", "demo");

        DisruptionOverride override = service.find("identity-provider").orElseThrow();
        assertFalse(override.reachable());
        assertEquals("simulated-network-policy-block", override.observation());
    }

    @Test
    void blankObservationGetsADefaultBasedOnReachability() {
        service.apply("telemetry-collector", false, "", null);
        service.apply("primary-database", true, "  ", null);

        assertEquals("simulated-unreachable", service.find("telemetry-collector").orElseThrow().observation());
        assertEquals("simulated-restored", service.find("primary-database").orElseThrow().observation());
    }

    @Test
    void clearRemovesOnlyTheNamedOverride() {
        service.apply("identity-provider", false, null, null);
        service.apply("telemetry-collector", false, null, null);

        assertTrue(service.clear("identity-provider"));
        assertTrue(service.find("identity-provider").isEmpty());
        assertTrue(service.find("telemetry-collector").isPresent());
    }

    @Test
    void clearingAnUnknownOverrideReturnsFalse() {
        assertFalse(service.clear("does-not-exist"));
    }

    @Test
    void clearAllRemovesEveryOverride() {
        service.apply("identity-provider", false, null, null);
        service.apply("telemetry-collector", false, null, null);

        service.clearAll();

        assertTrue(service.all().isEmpty());
    }
}
