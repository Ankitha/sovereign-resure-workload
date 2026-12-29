package com.sovereignrescue.clonerecovery.similarity;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Weighted similarity category configuration, matching the clone-based recovery workflow
 * specification: image 25%, configuration 25%, dependencies 20%, data structure 10%,
 * security and permissions 10%, normal behaviour 10%. Image and security are critical: a
 * mismatch in either blocks the test regardless of the overall weighted average.
 */
@Component
@ConfigurationProperties(prefix = "clone-recovery.similarity")
public class SimilarityProperties {

    private double imageWeight = 0.25;
    private double configurationWeight = 0.25;
    private double dependenciesWeight = 0.20;
    private double dataStructureWeight = 0.10;
    private double securityWeight = 0.10;
    private double behaviourWeight = 0.10;
    private double passThreshold = 0.85;

    public double getImageWeight() { return imageWeight; }
    public void setImageWeight(double imageWeight) { this.imageWeight = imageWeight; }
    public double getConfigurationWeight() { return configurationWeight; }
    public void setConfigurationWeight(double configurationWeight) { this.configurationWeight = configurationWeight; }
    public double getDependenciesWeight() { return dependenciesWeight; }
    public void setDependenciesWeight(double dependenciesWeight) { this.dependenciesWeight = dependenciesWeight; }
    public double getDataStructureWeight() { return dataStructureWeight; }
    public void setDataStructureWeight(double dataStructureWeight) { this.dataStructureWeight = dataStructureWeight; }
    public double getSecurityWeight() { return securityWeight; }
    public void setSecurityWeight(double securityWeight) { this.securityWeight = securityWeight; }
    public double getBehaviourWeight() { return behaviourWeight; }
    public void setBehaviourWeight(double behaviourWeight) { this.behaviourWeight = behaviourWeight; }
    public double getPassThreshold() { return passThreshold; }
    public void setPassThreshold(double passThreshold) { this.passThreshold = passThreshold; }
}
