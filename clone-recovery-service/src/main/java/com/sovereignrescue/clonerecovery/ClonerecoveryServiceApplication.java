package com.sovereignrescue.clonerecovery;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Clone-based recovery workflow microservice.
 *
 * <p>Captures the original application read-only, prepares an isolated clone, checks
 * similarity, runs a human-approved recovery test against the clone only, evaluates the
 * result with deterministic rules, offers a grounded AI-suggested fix that a human must
 * approve before an identical retest, then seals the evidence. The original application is
 * never mutated by this service.
 */
@SpringBootApplication
public class ClonerecoveryServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ClonerecoveryServiceApplication.class, args);
    }
}
