package com.sovereignrescue.clonerecovery.workflow;

import com.sovereignrescue.clonerecovery.exception.SimilarityBlockedException;
import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.CloneSnapshot;
import com.sovereignrescue.clonerecovery.model.Decision;
import com.sovereignrescue.clonerecovery.model.RunStatus;
import com.sovereignrescue.clonerecovery.model.WorkflowRun;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises the full eight-stage workflow end-to-end against this repository's own real
 * {@code k8s/base} manifests for {@code orders-api}, and separately confirms the similarity
 * gate blocks a deliberately dissimilar clone.
 */
@SpringBootTest
class CloneRecoveryOrchestratorIntegrationTest {

    @Autowired
    private CloneRecoveryOrchestrator orchestrator;

    private static final Path MANIFEST_DIR = Paths.get("..", "..", "k8s", "base").toAbsolutePath().normalize();

    @Test
    void endToEndAutomatedRunProducesASealedReportWithoutTouchingTheOriginal() {
        WorkflowRun run = orchestrator.runAutomated(MANIFEST_DIR, "orders-api", "integration-test-approver");

        assertThat(run.getStatus()).isEqualTo(RunStatus.SEALED);
        assertThat(run.getFinalReport()).isNotNull();
        assertThat(run.getFinalReport().originalUntouched()).isTrue();
        assertThat(run.getFinalReport().finalEvaluation().decision())
                .isIn(Decision.PASS, Decision.CONDITIONAL_PASS);
        assertThat(run.getFinalReport().statement()).contains("was not modified by this test");
        assertThat(run.getFinalReport().evidence().artifacts()).isNotEmpty();
        assertThat(run.getSimilarityReport().passed()).isTrue();
    }

    @Test
    void dissimilarCloneIsBlockedBeforeAnyDisruptionIsAttempted() {
        WorkflowRun run = orchestrator.createRun();
        orchestrator.capture(run.getRunId(), MANIFEST_DIR, "orders-api");
        orchestrator.createClone(run.getRunId());

        // Deliberately corrupt the clone's image digest to simulate an unsafe clone, without
        // touching the capture/clone services themselves.
        ApplicationSnapshot corrupted = tamperImageDigest(run.getCloneSnapshot().snapshot());
        run.setCloneSnapshot(new CloneSnapshot(run.getCloneSnapshot().cloneId(),
                run.getCloneSnapshot().sourceApplicationId(), corrupted, Instant.now(), List.of()));

        assertThatThrownBy(() -> orchestrator.checkSimilarity(run.getRunId()))
                .isInstanceOf(SimilarityBlockedException.class);
        assertThat(orchestrator.get(run.getRunId()).getStatus()).isEqualTo(RunStatus.BLOCKED_SIMILARITY);
    }

    private ApplicationSnapshot tamperImageDigest(ApplicationSnapshot snapshot) {
        return new ApplicationSnapshot(snapshot.applicationId(), snapshot.imageReference(),
                "sha256:tampered-digest", snapshot.configHash(), snapshot.capturedAt(),
                snapshot.dependencies(), snapshot.secretNames(), snapshot.metadata());
    }
}
