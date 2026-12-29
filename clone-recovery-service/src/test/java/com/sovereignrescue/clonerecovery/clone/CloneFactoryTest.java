package com.sovereignrescue.clonerecovery.clone;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.CloneSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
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

class CloneFactoryTest {

    private final CloneFactory cloneFactory = new CloneFactory();
    private final CloneSafetyValidator validator = new CloneSafetyValidator();

    @Test
    void createCloneReplacesExternalEndpointsWithMocksAndPreservesImageDigest() {
        DependencySpec registry = new DependencySpec("artifact-registry", "artifact-registry", NodeType.ARTIFACT_REGISTRY,
                BoundaryLocation.EXTERNAL, Criticality.HIGH, true, null, Set.of(RecoveryPhase.REBUILD),
                "https://registry-1.docker.io/v2/");
        DependencySpec database = new DependencySpec("primary-database", "primary-database", NodeType.DATASTORE,
                BoundaryLocation.INTERNAL, Criticality.CRITICAL, true, "backup-store", Set.of(RecoveryPhase.RUN), null);

        ApplicationSnapshot original = new ApplicationSnapshot("orders-api",
                "docker.io/sovereignrescue/orders-api:baseline", "sha256:abc", "sha256:cfg", Instant.now(),
                List.of(registry, database), Set.of("DB_USER", "DB_PASSWORD"), Map.of());

        CloneSnapshot clone = cloneFactory.createClone(original);

        assertThat(clone.snapshot().imageDigest()).isEqualTo(original.imageDigest());
        DependencySpec clonedRegistry = clone.snapshot().dependencies().stream()
                .filter(d -> d.id().equals("artifact-registry")).findFirst().orElseThrow();
        assertThat(clonedRegistry.endpoint()).startsWith("mock://");
        assertThat(validator.validate(clone)).isEmpty();
        assertThat(validator.containsForbiddenMaterial(clone)).isFalse();
    }

    @Test
    void validatorFlagsARealExternalEndpointThatSlippedThrough() {
        DependencySpec registry = new DependencySpec("artifact-registry", "artifact-registry", NodeType.ARTIFACT_REGISTRY,
                BoundaryLocation.EXTERNAL, Criticality.HIGH, true, null, Set.of(RecoveryPhase.REBUILD),
                "https://registry-1.docker.io/v2/");
        ApplicationSnapshot original = new ApplicationSnapshot("orders-api", "img", "sha256:abc", "sha256:cfg",
                Instant.now(), List.of(registry), Set.of(), Map.of());
        // Simulate a clone that (incorrectly) kept the real endpoint.
        CloneSnapshot unsafeClone = new CloneSnapshot("clone-1", "orders-api", original, Instant.now(), List.of());

        assertThat(validator.containsForbiddenMaterial(unsafeClone)).isTrue();
    }
}
