package com.sovereignrescue.clonerecovery.clone;

import com.sovereignrescue.clonerecovery.model.CloneSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Validates that a clone contains no material that could let it reach, or be mistaken for,
 * the original application. This is a hard gate: {@link #validate(CloneSnapshot)} returning a
 * non-empty violation list means the clone must not be used for a recovery test.
 */
@Service
public class CloneSafetyValidator {

    public List<String> validate(CloneSnapshot clone) {
        List<String> violations = new ArrayList<>();
        for (DependencySpec dep : clone.snapshot().dependencies()) {
            if (dep.boundaryLocation() == BoundaryLocation.EXTERNAL) {
                String endpoint = dep.endpoint();
                if (endpoint != null && !endpoint.startsWith("mock://")) {
                    violations.add("External dependency '" + dep.id() + "' still points at a real endpoint: " + endpoint);
                }
            }
        }
        if (clone.cloneId().equals(clone.sourceApplicationId())) {
            violations.add("Clone identifier must not equal the source application identifier");
        }
        return violations;
    }

    public boolean containsForbiddenMaterial(CloneSnapshot clone) {
        return !validate(clone).isEmpty();
    }
}
