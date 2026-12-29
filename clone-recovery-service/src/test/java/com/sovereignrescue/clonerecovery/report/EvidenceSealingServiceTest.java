package com.sovereignrescue.clonerecovery.report;

import com.sovereignrescue.clonerecovery.model.SealedEvidencePackage;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EvidenceSealingServiceTest {

    private final EvidenceSealingService service = new EvidenceSealingService("test-signing-key");

    @Test
    void sealProducesAVerifiableHashChainedPackage() {
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.put("a.json", "{\"a\":1}");
        artifacts.put("b.json", "{\"b\":2}");

        SealedEvidencePackage sealed = service.seal(artifacts);

        assertThat(sealed.artifacts()).hasSize(2);
        assertThat(sealed.packageHash()).startsWith("sha256:");
        assertThat(sealed.signature()).startsWith("hmac-sha256:");
        assertThat(service.verify(sealed)).isTrue();
    }

    @Test
    void tamperingWithAnArtifactBreaksVerification() {
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.put("a.json", "{\"a\":1}");
        SealedEvidencePackage sealed = service.seal(artifacts);

        SealedEvidencePackage tampered = new SealedEvidencePackage(
                java.util.List.of(new com.sovereignrescue.clonerecovery.model.EvidenceArtifact(
                        sealed.artifacts().get(0).name(), sealed.artifacts().get(0).contentHash(), "{\"a\":999}")),
                sealed.packageHash(), sealed.signature(), sealed.previousHash());

        assertThat(service.verify(tampered)).isFalse();
    }
}
