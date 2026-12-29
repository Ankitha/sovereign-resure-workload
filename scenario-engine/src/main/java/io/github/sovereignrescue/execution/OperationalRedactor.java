package io.github.sovereignrescue.execution;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class OperationalRedactor {
    private static final String REDACTED = "[REDACTED]";

    private OperationalRedactor() {}

    static String redact(String value) {
        if (value == null) return "";
        return value.replaceAll("(?i)(bearer\\s+)[^\\s,;]+", "$1" + REDACTED)
                .replaceAll("(?i)((?:token|password|credential|authorization)\\s*[=:]\\s*)[^\\s,;]+",
                        "$1" + REDACTED);
    }

    static Map<String, String> redact(Map<String, String> values) {
        if (values == null || values.isEmpty()) return Map.of();
        Map<String, String> result = new LinkedHashMap<>();
        values.forEach((key, value) -> result.put(key, sensitive(key) ? REDACTED : redact(value)));
        return Map.copyOf(result);
    }

    private static boolean sensitive(String key) {
        String normalized = key == null ? "" : key.toLowerCase(Locale.ROOT);
        return normalized.contains("token") || normalized.contains("password")
                || normalized.contains("secret") || normalized.contains("credential")
                || normalized.contains("authorization") || normalized.endsWith("key");
    }
}
