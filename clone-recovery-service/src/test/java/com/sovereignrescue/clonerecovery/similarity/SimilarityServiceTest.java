package com.sovereignrescue.clonerecovery.similarity;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import com.sovereignrescue.clonerecovery.model.SimilarityReport;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import io.github.sovereignrescue.model.Domain.Criticality;
import io.github.sovereignrescue.model.Domain.NodeType;
import io.github.sovereignrescue.model.Domain.RecoveryPhase;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SimilarityServiceTest {

    private final SimilarityService service = new SimilarityService(new SimilarityProperties());

    private ApplicationSnapshot snapshot(String imageDigest, String configHash, Map<String, String> metadata) {
        DependencySpec dependency = new DependencySpec("primary-database", "primary-database", NodeType.DATASTORE,
                BoundaryLocation.INTERNAL, Criticality.CRITICAL, true, "backup-store",
                Set.of(RecoveryPhase.RUN, RecoveryPhase.RECOVER), null);
        return new ApplicationSnapshot("orders-api", "docker.io/sovereignrescue/orders-api:baseline",
                imageDigest, configHash, Instant.now(), List.of(dependency), Set.of("DB_USER", "DB_PASSWORD"), metadata);
    }

    @Test
    void identicalSnapshotsPassWithPerfectScore() {
        Map<String, String> metadata = Map.of("sovereignBoundaryId", "sovereign-a",
                "operatorServiceAccount", "internal-operator", "rtoSeconds", "300");
        ApplicationSnapshot original = snapshot("sha256:abc", "sha256:cfg", metadata);
        ApplicationSnapshot clone = snapshot("sha256:abc", "sha256:cfg", metadata);

        SimilarityReport report = service.compare(original, clone);

        assertThat(report.passed()).isTrue();
        assertThat(report.criticalMismatch()).isFalse();
        assertThat(report.weightedScore()).isEqualTo(1.0);
        assertThat(report.mismatches()).isEmpty();
    }

    @Test
    void imageMismatchIsCriticalAndBlocksRegardlessOfOtherScores() {
        Map<String, String> metadata = Map.of("sovereignBoundaryId", "sovereign-a",
                "operatorServiceAccount", "internal-operator", "rtoSeconds", "300");
        ApplicationSnapshot original = snapshot("sha256:abc", "sha256:cfg", metadata);
        ApplicationSnapshot clone = snapshot("sha256:different", "sha256:cfg", metadata);

        SimilarityReport report = service.compare(original, clone);

        assertThat(report.criticalMismatch()).isTrue();
        assertThat(report.passed()).isFalse();
        assertThat(report.mismatches()).anyMatch(m -> m.contains("image"));
    }

    @Test
    void securityMismatchIsCriticalAndBlocksEvenWithHighWeightedScore() {
        Map<String, String> originalMetadata = Map.of("sovereignBoundaryId", "sovereign-a",
                "operatorServiceAccount", "internal-operator", "rtoSeconds", "300");
        Map<String, String> cloneMetadata = Map.of("sovereignBoundaryId", "sovereign-a",
                "operatorServiceAccount", "external-operator", "rtoSeconds", "300");
        ApplicationSnapshot original = snapshot("sha256:abc", "sha256:cfg", originalMetadata);
        ApplicationSnapshot clone = snapshot("sha256:abc", "sha256:cfg", cloneMetadata);

        SimilarityReport report = service.compare(original, clone);

        assertThat(report.criticalMismatch()).isTrue();
        assertThat(report.passed()).isFalse();
        // Weighted score should still be high (only one of six categories differs).
        assertThat(report.weightedScore()).isGreaterThan(0.85);
    }

    @Test
    void nonCriticalConfigurationMismatchCanStillBlockIfBelowThreshold() {
        Map<String, String> metadata = Map.of("sovereignBoundaryId", "sovereign-a",
                "operatorServiceAccount", "internal-operator", "rtoSeconds", "300");
        ApplicationSnapshot original = snapshot("sha256:abc", "sha256:cfg-original", metadata);
        ApplicationSnapshot clone = snapshot("sha256:abc", "sha256:cfg-drifted", metadata);

        SimilarityReport report = service.compare(original, clone);

        assertThat(report.criticalMismatch()).isFalse();
        assertThat(report.weightedScore()).isLessThan(1.0);
    }
}
