package com.infraxen.cloud.actions;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Sanitizes action parameters and audit event details before persistence so
 * credentials, tokens, secrets, or executable command/script payloads are never
 * persisted in plaintext.
 */
@Component
public class InfrastructureActionParameterSanitizer {

    private static final Set<String> SENSITIVE_OR_FORBIDDEN_KEYS = Set.of(
            "awsaccesskeyid",
            "awssecretaccesskey",
            "secretaccesskey",
            "sessiontoken",
            "credentials",
            "rolearn",
            "password",
            "secret",
            "token",
            "apikey",
            "authorization",
            "command",
            "script",
            "shell",
            "cli",
            "terraform",
            "payload",
            "execute"
    );

    public Map<String, Object> sanitizeActionParameters(
            InfrastructureActionDescriptor descriptor,
            Map<String, Object> rawParameters) {

        if (descriptor == null || rawParameters == null || rawParameters.isEmpty()) {
            return Map.of();
        }
        Set<String> allowedKeys = descriptor.allowedParameterKeys() == null
                ? Set.of()
                : descriptor.allowedParameterKeys();

        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (String allowedKey : allowedKeys.stream().sorted().toList()) {
            if (!rawParameters.containsKey(allowedKey) || isSensitiveKey(allowedKey)) {
                continue;
            }
            Object value = rawParameters.get(allowedKey);
            if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                sanitized.put(allowedKey, value);
            }
        }
        return Map.copyOf(sanitized);
    }

    public Map<String, Object> sanitizeAuditDetails(Map<String, Object> rawDetails) {
        if (rawDetails == null || rawDetails.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (String key : rawDetails.keySet().stream().filter(k -> k != null && !k.isBlank()).sorted().toList()) {
            if (isSensitiveKey(key)) {
                sanitized.put(key, "[REDACTED]");
                continue;
            }
            Object value = rawDetails.get(key);
            if (value instanceof String strVal) {
                String safeStr = SensitiveDataSanitizer.sanitizeText(strVal, 500);
                if (safeStr != null) {
                    sanitized.put(key, safeStr);
                }
            } else if (value instanceof Number || value instanceof Boolean) {
                sanitized.put(key, value);
            } else if (value instanceof Map<?, ?> nested) {
                Map<String, Object> nestedSafe = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : nested.entrySet()) {
                    if (entry.getKey() != null) {
                        String nk = entry.getKey().toString();
                        if (isSensitiveKey(nk)) {
                            nestedSafe.put(nk, "[REDACTED]");
                        } else if (entry.getValue() instanceof String nestedStr) {
                            String safeNested = SensitiveDataSanitizer.sanitizeText(nestedStr, 500);
                            if (safeNested != null) {
                                nestedSafe.put(nk, safeNested);
                            }
                        } else if (entry.getValue() instanceof Number || entry.getValue() instanceof Boolean) {
                            nestedSafe.put(nk, entry.getValue());
                        }
                    }
                }
                sanitized.put(key, Map.copyOf(nestedSafe));
            }
        }
        return Map.copyOf(sanitized);
    }

    private boolean isSensitiveKey(String key) {
        if (key == null) {
            return true;
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        if (SENSITIVE_OR_FORBIDDEN_KEYS.contains(normalized)) {
            return true;
        }
        return normalized.contains("secret")
                || normalized.contains("password")
                || normalized.contains("token")
                || normalized.contains("credential");
    }
}