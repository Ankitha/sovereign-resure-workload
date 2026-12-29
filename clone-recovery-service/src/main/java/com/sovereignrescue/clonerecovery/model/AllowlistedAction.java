package com.sovereignrescue.clonerecovery.model;

import java.util.Map;

public record AllowlistedAction(AllowlistedActionType type, String description, Map<String, String> parameters) {
}
