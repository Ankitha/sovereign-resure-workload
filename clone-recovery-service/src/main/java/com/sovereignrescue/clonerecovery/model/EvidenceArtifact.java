package com.sovereignrescue.clonerecovery.model;

/** One sealed evidence artifact: its serialized content plus its own SHA-256 hash. */
public record EvidenceArtifact(String name, String contentHash, String content) {
}
