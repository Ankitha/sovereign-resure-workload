package com.sovereignrescue.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static com.sovereignrescue.api.Models.*;

final class EvidenceSupport {
    private EvidenceSupport() {}
    static String hash(String text) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static Evidence evidence(Run run, String requirement, String observation, String result,
                             String source, int confidence, String sanitizedRaw) {
        int cap = source.equals("simulation") ? 70 : source.equals("static") ? 50 : 100;
        Instant now = Instant.now();
        String id = UUID.randomUUID().toString();
        String timestamp = now.toString();
        String expiresAt = now.plusSeconds(3600).toString();
        String digest = hash(String.join("\n", id, run.id, requirement, observation, result, source,
                Integer.toString(Math.clamp(confidence, 0, cap)), timestamp, expiresAt, sanitizedRaw));
        return new Evidence(id, requirement, observation, result, source, Math.clamp(confidence, 0, cap),
                timestamp, digest, sanitizedRaw, List.of("evidence-provenance-v1"), expiresAt, run.id);
    }
    static Score score(List<Evidence> evidence) {
        if (evidence.isEmpty()) return new Score(0, 0);
        // One latest observation per requirement; UNKNOWN counts in the denominator.
        Map<String, Evidence> latest = new LinkedHashMap<>();
        evidence.forEach(e -> latest.put(e.requirement(), e));
        int pass = 0;
        int confidence = 0;
        for (Evidence e : latest.values()) {
            boolean current = Instant.parse(e.expiresAt()).isAfter(Instant.now());
            if (current && e.result().equals("PASS")) pass++;
            confidence += current ? e.confidence() : 0;
        }
        return new Score(100 * pass / latest.size(), confidence / latest.size());
    }
    static void event(Run run, String severity, String message, String details) {
        run.events.add(new Event(Instant.now().toString(), severity, message, details));
    }
}
