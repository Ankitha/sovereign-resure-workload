package com.sovereignrescue.clonerecovery.report;

import com.sovereignrescue.clonerecovery.model.EvidenceArtifact;
import com.sovereignrescue.clonerecovery.model.SealedEvidencePackage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Stage 8, part 1: seal the evidence.
 *
 * <p>Follows the same hash-chained, append-only pattern {@code orders-api}'s
 * {@code EvidenceService} already established in this repository: each artifact's content hash
 * is folded into a running chain seeded by 64 zeros, so the final package hash attests to the
 * exact sequence and content of every artifact. The package hash is then signed (HMAC-SHA256)
 * so tampering after sealing is detectable.
 */
@Service
public class EvidenceSealingService {

    private static final String GENESIS_HASH = "0".repeat(64);

    private final String signingKey;

    public EvidenceSealingService(
            @Value("${clone-recovery.report.signing-key:dev-only-clone-recovery-signing-key}") String signingKey) {
        this.signingKey = signingKey;
    }

    public SealedEvidencePackage seal(Map<String, String> namedArtifactContents) {
        List<EvidenceArtifact> artifacts = new ArrayList<>();
        String previousHash = GENESIS_HASH;
        for (Map.Entry<String, String> entry : namedArtifactContents.entrySet()) {
            String contentHash = sha256Hex(entry.getValue());
            previousHash = sha256Hex(previousHash + contentHash);
            artifacts.add(new EvidenceArtifact(entry.getKey(), "sha256:" + contentHash, entry.getValue()));
        }
        String packageHash = "sha256:" + previousHash;
        String signature = "hmac-sha256:" + hmacSha256Hex(packageHash);
        return new SealedEvidencePackage(artifacts, packageHash, signature, "sha256:" + GENESIS_HASH);
    }

    public boolean verify(SealedEvidencePackage sealed) {
        String previousHash = GENESIS_HASH;
        for (EvidenceArtifact artifact : sealed.artifacts()) {
            String expectedHash = "sha256:" + sha256Hex(artifact.content());
            if (!expectedHash.equals(artifact.contentHash())) {
                return false;
            }
            previousHash = sha256Hex(previousHash + sha256Hex(artifact.content()));
        }
        String expectedPackageHash = "sha256:" + previousHash;
        return expectedPackageHash.equals(sealed.packageHash())
                && ("hmac-sha256:" + hmacSha256Hex(expectedPackageHash)).equals(sealed.signature());
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private String hmacSha256Hex(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return toHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 signing failed", e);
        }
    }

    private String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
