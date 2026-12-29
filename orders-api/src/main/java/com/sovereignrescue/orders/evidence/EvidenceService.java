package com.sovereignrescue.orders.evidence;

import com.sovereignrescue.orders.boundary.ProbeResult;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Append-only, SHA-256 sealed evidence ledger.
 *
 * <p>Every probe result is turned into one sealed {@link EvidenceRecord}.
 * Each record's hash is computed over its own observation plus the previous
 * record's hash, so the ledger is a hash chain: the genesis record chains
 * from a fixed all-zero hash, and tampering with an earlier entry breaks
 * every hash computed after it.
 *
 * <p>Entries are never mutated or removed once sealed; {@link #record}
 * only appends, and {@link #ledger()} returns a read-only snapshot.
 */
@Service
public class EvidenceService {

    private static final String GENESIS_HASH = "0".repeat(64);

    private final List<EvidenceRecord> ledger = new ArrayList<>();
    private final AtomicLong sequence = new AtomicLong(0);

    /**
     * Seals one evidence record for a single probe result and appends it to
     * the ledger.
     *
     * <p>The result inverts for dependencies that cross the boundary: a
     * reachable external dependency is an active violation ({@link
     * EvidenceRecord#RESULT_FAIL}); an unreachable one proves the boundary
     * holds ({@link EvidenceRecord#RESULT_PASS}). For in-boundary
     * dependencies, reachable is a pass and unreachable is a fail.
     */
    public synchronized EvidenceRecord record(ProbeResult result) {
        String previousHash = ledger.isEmpty() ? GENESIS_HASH : ledger.get(ledger.size() - 1).hash();
        long seq = sequence.incrementAndGet();
        Instant sealedAt = Instant.now();
        boolean violation = result.isActiveBoundaryViolation();
        String outcome = (result.crossesBoundary() == result.reachable())
                ? EvidenceRecord.RESULT_FAIL
                : EvidenceRecord.RESULT_PASS;
        Instant expiresAt = result.observedAt().plus(EvidenceRecord.LIVE_TTL);

        String hash = "sha256:" + sha256(String.join("|",
                String.valueOf(seq),
                result.dependencyId(),
                String.valueOf(result.reachable()),
                String.valueOf(result.crossesBoundary()),
                String.valueOf(violation),
                outcome,
                String.valueOf(result.observation()),
                String.valueOf(result.observedAt()),
                sealedAt.toString(),
                previousHash));

        EvidenceRecord evidenceRecord = new EvidenceRecord(
                seq,
                result.dependencyId(),
                result.reachable(),
                result.crossesBoundary(),
                violation,
                outcome,
                EvidenceRecord.LEVEL_LIVE,
                1.00,
                result.observation(),
                result.observedAt(),
                sealedAt,
                expiresAt,
                previousHash,
                hash);

        ledger.add(evidenceRecord);
        return evidenceRecord;
    }

    /**
     * Seals one evidence record per probe result, in order, and returns just
     * the records created by this call.
     */
    public synchronized List<EvidenceRecord> record(List<ProbeResult> results) {
        List<EvidenceRecord> sealed = new ArrayList<>(results.size());
        for (ProbeResult result : results) {
            sealed.add(record(result));
        }
        return sealed;
    }

    /**
     * Full, read-only view of every record sealed so far, oldest first.
     */
    public synchronized List<EvidenceRecord> ledger() {
        return Collections.unmodifiableList(new ArrayList<>(ledger));
    }

    /**
     * Re-walks the chain and confirms every record's hash still matches its
     * observation and the hash of the record before it.
     */
    public synchronized boolean verifyChain() {
        String previousHash = GENESIS_HASH;
        for (EvidenceRecord evidenceRecord : ledger) {
            String expected = "sha256:" + sha256(String.join("|",
                    String.valueOf(evidenceRecord.sequence()),
                    evidenceRecord.dependencyId(),
                    String.valueOf(evidenceRecord.reachable()),
                    String.valueOf(evidenceRecord.crossesBoundary()),
                    String.valueOf(evidenceRecord.activeBoundaryViolation()),
                    evidenceRecord.result(),
                    String.valueOf(evidenceRecord.observation()),
                    String.valueOf(evidenceRecord.observedAt()),
                    evidenceRecord.sealedAt().toString(),
                    previousHash));
            if (!expected.equals(evidenceRecord.hash())) {
                return false;
            }
            previousHash = evidenceRecord.hash();
        }
        return true;
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}
