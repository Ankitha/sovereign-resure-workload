package com.sovereignrescue.clonerecovery.evaluation;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Deterministic thresholds used only by {@link EvaluationService}; never consulted by the AI suggestion stage. */
@Component
@ConfigurationProperties(prefix = "clone-recovery.evaluation")
public class EvaluationProperties {

    private double passRecoveryReadinessThreshold = 0.8;
    private double passEvidenceConfidenceThreshold = 0.6;

    public double getPassRecoveryReadinessThreshold() { return passRecoveryReadinessThreshold; }
    public void setPassRecoveryReadinessThreshold(double value) { this.passRecoveryReadinessThreshold = value; }
    public double getPassEvidenceConfidenceThreshold() { return passEvidenceConfidenceThreshold; }
    public void setPassEvidenceConfidenceThreshold(double value) { this.passEvidenceConfidenceThreshold = value; }
}
