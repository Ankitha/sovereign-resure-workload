package com.sovereignrescue.api;

import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("rescue")
public class RescueProperties {
    private String metadataPath = "./data/metadata.json";
    private boolean liveEnabled;
    private boolean clusterReadEnabled;
    private int commandTimeoutSeconds = 15;
    private int observationTimeoutSeconds = 60;
    private int pollMillis = 1000;
    private String kubectl = "kubectl";
    private String ollamaUrl = "";
    private String ollamaModel = "llama3.2";
    private List<Cluster> clusters = new ArrayList<>();
    private List<Target> targets = new ArrayList<>();

    public record Cluster(String id, String name, String context, List<String> namespaces) {}
    public record Target(String clusterId, String namespace, String deployment, String container,
                         boolean nonProduction, Map<String, String> localImages) {}
    public String getMetadataPath() { return metadataPath; }
    public void setMetadataPath(String value) { metadataPath = value; }
    public boolean isLiveEnabled() { return liveEnabled; }
    public void setLiveEnabled(boolean value) { liveEnabled = value; }
    public boolean isClusterReadEnabled() { return clusterReadEnabled; }
    public void setClusterReadEnabled(boolean value) { clusterReadEnabled = value; }
    public int getCommandTimeoutSeconds() { return Math.clamp(commandTimeoutSeconds, 1, 30); }
    public void setCommandTimeoutSeconds(int value) { commandTimeoutSeconds = value; }
    public int getObservationTimeoutSeconds() { return Math.clamp(observationTimeoutSeconds, 1, 120); }
    public void setObservationTimeoutSeconds(int value) { observationTimeoutSeconds = value; }
    public int getPollMillis() { return Math.clamp(pollMillis, 10, 5000); }
    public void setPollMillis(int value) { pollMillis = value; }
    public String getKubectl() { return kubectl; }
    public void setKubectl(String value) { kubectl = value; }
    public String getOllamaUrl() { return ollamaUrl; }
    public void setOllamaUrl(String value) { ollamaUrl = value; }
    public String getOllamaModel() { return ollamaModel; }
    public void setOllamaModel(String value) { ollamaModel = value; }
    public List<Cluster> getClusters() { return clusters; }
    public void setClusters(List<Cluster> value) { clusters = value; }
    public List<Target> getTargets() { return targets; }
    public void setTargets(List<Target> value) { targets = value; }
}
