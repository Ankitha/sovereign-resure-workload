package com.sovereignrescue.clonerecovery.similarity;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import com.sovereignrescue.clonerecovery.model.SimilarityCategoryScore;
import com.sovereignrescue.clonerecovery.model.SimilarityReport;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 3: check similarity before testing.
 *
 * <p>Compares a clone against the original across six weighted categories. Image and security
 * are critical categories: any mismatch there blocks the test outright, independent of the
 * overall weighted score, mirroring the specification's rule that "critical mismatches force
 * a block regardless of score."
 */
@Service
public class SimilarityService {

    private final SimilarityProperties properties;

    public SimilarityService(SimilarityProperties properties) {
        this.properties = properties;
    }

    public SimilarityReport compare(ApplicationSnapshot original, ApplicationSnapshot clone) {
        List<String> mismatches = new ArrayList<>();
        List<SimilarityCategoryScore> categories = new ArrayList<>();

        categories.add(scoreImage(original, clone, mismatches));
        categories.add(scoreConfiguration(original, clone, mismatches));
        categories.add(scoreDependencies(original, clone, mismatches));
        categories.add(scoreDataStructure(original, clone, mismatches));
        categories.add(scoreSecurity(original, clone, mismatches));
        categories.add(scoreBehaviour(original, clone, mismatches));

        double weightedScore = categories.stream()
                .mapToDouble(c -> c.weight() * c.score())
                .sum();
        boolean criticalMismatch = categories.stream()
                .anyMatch(c -> c.critical() && c.score() < 1.0);
        boolean passed = !criticalMismatch && weightedScore >= properties.getPassThreshold();

        return new SimilarityReport(categories, weightedScore, criticalMismatch, passed, mismatches);
    }

    private SimilarityCategoryScore scoreImage(ApplicationSnapshot original, ApplicationSnapshot clone, List<String> mismatches) {
        boolean matches = original.imageDigest().equals(clone.imageDigest());
        if (!matches) {
            mismatches.add("Application image digest differs from the original");
        }
        return new SimilarityCategoryScore("image", properties.getImageWeight(), true,
                matches ? 1.0 : 0.0, matches ? "Image digest matches exactly" : "Image digest mismatch");
    }

    private SimilarityCategoryScore scoreConfiguration(ApplicationSnapshot original, ApplicationSnapshot clone, List<String> mismatches) {
        boolean matches = original.configHash().equals(clone.configHash());
        if (!matches) {
            mismatches.add("Application configuration hash differs from the original");
        }
        return new SimilarityCategoryScore("configuration", properties.getConfigurationWeight(), false,
                matches ? 1.0 : 0.0, matches ? "Configuration hash matches" : "Configuration hash mismatch");
    }

    private SimilarityCategoryScore scoreDependencies(ApplicationSnapshot original, ApplicationSnapshot clone, List<String> mismatches) {
        Map<String, DependencySpec> originalDeps = indexById(original.dependencies());
        Map<String, DependencySpec> cloneDeps = indexById(clone.dependencies());
        int total = originalDeps.size();
        int matched = 0;
        for (Map.Entry<String, DependencySpec> entry : originalDeps.entrySet()) {
            DependencySpec clonedDep = cloneDeps.get(entry.getKey());
            if (clonedDep != null && dependencyStructurallyMatches(entry.getValue(), clonedDep)) {
                matched++;
            } else {
                mismatches.add("Dependency '" + entry.getKey() + "' is missing or structurally different in the clone");
            }
        }
        double score = total == 0 ? 1.0 : (double) matched / total;
        return new SimilarityCategoryScore("dependencies", properties.getDependenciesWeight(), false,
                score, matched + "/" + total + " dependencies match");
    }

    /**
     * Endpoints for external dependencies are deliberately replaced with mocks during cloning
     * for safety, so a differing external endpoint is not treated as a similarity mismatch --
     * only type, criticality, boundary location and fallback wiring must agree.
     */
    private boolean dependencyStructurallyMatches(DependencySpec original, DependencySpec clone) {
        boolean endpointMatches = original.boundaryLocation() == BoundaryLocation.EXTERNAL
                || java.util.Objects.equals(original.endpoint(), clone.endpoint());
        return original.type() == clone.type()
                && original.boundaryLocation() == clone.boundaryLocation()
                && original.criticality() == clone.criticality()
                && java.util.Objects.equals(original.fallbackId(), clone.fallbackId())
                && endpointMatches;
    }

    private SimilarityCategoryScore scoreDataStructure(ApplicationSnapshot original, ApplicationSnapshot clone, List<String> mismatches) {
        boolean matches = original.secretNames().equals(clone.secretNames());
        if (!matches) {
            mismatches.add("Set of secret names differs from the original (data structure shape changed)");
        }
        return new SimilarityCategoryScore("data-structure", properties.getDataStructureWeight(), false,
                matches ? 1.0 : 0.0, matches ? "Secret/data shape matches" : "Secret/data shape mismatch");
    }

    private SimilarityCategoryScore scoreSecurity(ApplicationSnapshot original, ApplicationSnapshot clone, List<String> mismatches) {
        boolean matches = java.util.Objects.equals(
                        original.metadata().get("sovereignBoundaryId"), clone.metadata().get("sovereignBoundaryId"))
                && java.util.Objects.equals(
                        original.metadata().get("operatorServiceAccount"), clone.metadata().get("operatorServiceAccount"));
        if (!matches) {
            mismatches.add("Security/permissions posture (boundary id or operator identity) differs from the original");
        }
        return new SimilarityCategoryScore("security", properties.getSecurityWeight(), true,
                matches ? 1.0 : 0.0, matches ? "Security posture matches" : "Security posture mismatch");
    }

    private SimilarityCategoryScore scoreBehaviour(ApplicationSnapshot original, ApplicationSnapshot clone, List<String> mismatches) {
        boolean matches = java.util.Objects.equals(original.metadata().get("rtoSeconds"), clone.metadata().get("rtoSeconds"));
        if (!matches) {
            mismatches.add("Normal behaviour contract (RTO) differs from the original");
        }
        return new SimilarityCategoryScore("behaviour", properties.getBehaviourWeight(), false,
                matches ? 1.0 : 0.0, matches ? "Behavioural contract matches" : "Behavioural contract mismatch");
    }

    private Map<String, DependencySpec> indexById(List<DependencySpec> dependencies) {
        Map<String, DependencySpec> map = new HashMap<>();
        dependencies.forEach(dep -> map.put(dep.id(), dep));
        return map;
    }
}
