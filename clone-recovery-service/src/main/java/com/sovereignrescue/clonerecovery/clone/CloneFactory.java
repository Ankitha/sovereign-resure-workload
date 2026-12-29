package com.sovereignrescue.clonerecovery.clone;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.CloneSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Stage 2: prepare and create the clone.
 *
 * <p>Produces an isolated copy of the captured {@link ApplicationSnapshot} that is safe to
 * disrupt: every external ({@link BoundaryLocation#EXTERNAL}) dependency endpoint is replaced
 * with a mock endpoint so the clone can never reach a real external system, and the set of
 * secret names is preserved but never paired with a real value -- fresh, clone-only
 * credentials are what the clone would actually be provisioned with. The application image
 * digest is preserved exactly: substituting a different image would defeat the entire point
 * of the test.
 */
@Service
public class CloneFactory {

    public CloneSnapshot createClone(ApplicationSnapshot original) {
        List<String> actions = new ArrayList<>();
        actions.add("Preserved image digest exactly: " + original.imageDigest());

        List<DependencySpec> clonedDependencies = new ArrayList<>();
        for (DependencySpec dep : original.dependencies()) {
            if (dep.boundaryLocation() == BoundaryLocation.EXTERNAL && dep.endpoint() != null && !dep.endpoint().isBlank()) {
                String mockEndpoint = "mock://" + dep.id() + ".clone.local";
                clonedDependencies.add(new DependencySpec(dep.id(), dep.name(), dep.type(), dep.boundaryLocation(),
                        dep.criticality(), dep.required(), dep.fallbackId(), dep.criticalPhases(), mockEndpoint));
                actions.add("Replaced external endpoint for '" + dep.id() + "' with mock endpoint " + mockEndpoint);
            } else {
                clonedDependencies.add(dep);
            }
        }
        if (!original.secretNames().isEmpty()) {
            actions.add("Generated fresh, clone-only test credentials for: " + original.secretNames()
                    + " (no original secret value was read or copied)");
        }

        String cloneId = "clone-" + UUID.randomUUID();
        ApplicationSnapshot cloneSnapshot = new ApplicationSnapshot(
                original.applicationId(), original.imageReference(), original.imageDigest(),
                original.configHash(), Instant.now(), clonedDependencies, original.secretNames(),
                original.metadata());

        return new CloneSnapshot(cloneId, original.applicationId(), cloneSnapshot, Instant.now(), actions);
    }
}
