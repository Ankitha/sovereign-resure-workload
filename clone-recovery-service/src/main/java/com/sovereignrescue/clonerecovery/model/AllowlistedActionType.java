package com.sovereignrescue.clonerecovery.model;

/**
 * The closed set of fix actions the AI suggestion stage is allowed to propose. Every entry is
 * a configuration-level, reversible adjustment -- never a code change, credential change, or
 * anything that touches the original application.
 */
public enum AllowlistedActionType {
    ADD_FALLBACK_ROUTE,
    ADJUST_HEALTH_CHECK_THRESHOLD,
    RETRY_WITH_BACKOFF,
    INCREASE_TIMEOUT_WITHIN_POLICY,
    NONE_NO_SAFE_FIX
}
