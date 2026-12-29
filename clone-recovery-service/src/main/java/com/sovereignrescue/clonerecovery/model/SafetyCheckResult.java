package com.sovereignrescue.clonerecovery.model;

import java.util.List;

public record SafetyCheckResult(List<SafetyCheck> checks, boolean passed) {
}
