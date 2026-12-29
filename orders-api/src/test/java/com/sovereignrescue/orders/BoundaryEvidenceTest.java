package com.sovereignrescue.orders;

import com.sovereignrescue.orders.boundary.ProbeResult;
import com.sovereignrescue.orders.evidence.EvidenceRecord;
import com.sovereignrescue.orders.evidence.EvidenceService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * These tests pin the evidence semantics. If they change, the scoring engine's
 * interpretation changes with them, so they must change deliberately.
 */
class BoundaryEvidenceTest {

    private final EvidenceService evidenceService = new EvidenceService();

    private ProbeResult probe(String id, String type, String location, boolean reachable,
                              List<String> criticalFor, String fallback) {
        return new ProbeResult(id, id, type, location, "https://example.invalid",
                criticalFor, fallback, reachable, "external".equals(location),
                reachable ? "http-200" : "dns-resolution-failed", 12, Instant.now());
    }

    @Test
    void reachableExternalDependencyIsAnActiveBoundaryViolation() {
        ProbeResult result = probe("public-registry", "artifact-store", "external", true,
                List.of("rebuild", "recover"), "");

        assertTrue(result.isActiveBoundaryViolation());
        assertEquals(EvidenceRecord.RESULT_FAIL, evidenceService.record(result).result());
    }

    @Test
    void unreachableExternalDependencyProvesTheBoundaryHolds() {
        ProbeResult result = probe("public-registry", "artifact-store", "external", false,
                List.of("rebuild", "recover"), "");

        assertFalse(result.isActiveBoundaryViolation());
        assertEquals(EvidenceRecord.RESULT_PASS, evidenceService.record(result).result());
    }

    @Test
    void unreachableInBoundaryDependencyFails() {
        ProbeResult result = probe("local-registry", "artifact-store", "sovereign", false,
                List.of("rebuild"), "");

        assertEquals(EvidenceRecord.RESULT_FAIL, evidenceService.record(result).result());
    }

    @Test
    void unreachableDependencyWithFallbackDoesNotBlockTheJob() {
        ProbeResult withFallback = probe("public-registry", "artifact-store", "external", false,
                List.of("recover"), "local-registry");
        ProbeResult withoutFallback = probe("public-registry", "artifact-store", "external", false,
                List.of("recover"), "");

        assertFalse(withFallback.blocks("recover"));
        assertTrue(withoutFallback.blocks("recover"));
    }

    @Test
    void aDependencyOnlyBlocksTheJobsItIsCriticalFor() {
        ProbeResult result = probe("telemetry", "monitoring", "external", false,
                List.of("observe"), "");

        assertTrue(result.blocks("observe"));
        assertFalse(result.blocks("run"));
        assertFalse(result.blocks("recover"));
    }

    @Test
    void liveEvidenceCarriesFullConfidenceAndIsSealed() {
        EvidenceRecord record = evidenceService.record(
                probe("primary-database", "datastore", "sovereign", true, List.of("run"), ""));

        assertEquals(EvidenceRecord.LEVEL_LIVE, record.level());
        assertEquals(1.00, record.baseConfidence());
        assertTrue(record.hash().startsWith("sha256:"));
        assertTrue(record.expiresAt().isAfter(record.observedAt()));
    }

    @Test
    void ledgerIsAppendOnly() {
        evidenceService.record(probe("a", "datastore", "sovereign", true, List.of("run"), ""));
        evidenceService.record(probe("a", "datastore", "sovereign", false, List.of("run"), ""));

        List<EvidenceRecord> ledger = evidenceService.ledger();
        assertEquals(2, ledger.size());
        assertEquals(EvidenceRecord.RESULT_PASS, ledger.get(0).result());
        assertEquals(EvidenceRecord.RESULT_FAIL, ledger.get(1).result());
    }
}
