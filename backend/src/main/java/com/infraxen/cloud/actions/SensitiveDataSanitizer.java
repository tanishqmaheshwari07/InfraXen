package com.infraxen.cloud.actions;

import java.util.regex.Pattern;

/**
 * Redacts credential-like values, tokens, secrets, headers, and log-injection
 * control sequences from diagnostic error text, failure messages, audit values,
 * and log strings while preserving diagnostic codes and exception types.
 */
public final class SensitiveDataSanitizer {

    private static final int DEFAULT_MAX_LEN = 500;

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\r\\n\\t\\p{Cntrl}]+");
    private static final Pattern ANSI_ESCAPE = Pattern.compile("\\u001B\\[[;\\d]*[ -/]*[@-~]");
    private static final Pattern JWT_PATTERN = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]*");
    private static final Pattern AWS_ACCESS_KEY_ID = Pattern.compile(
            "\\b(?:AKIA|ASIA|AROA|AIDA|ANPA|ANVA|APKA)[0-9A-Z]{16}\\b");
    private static final Pattern AUTH_SCHEME_TOKEN = Pattern.compile(
            "(?i)\\b(Authorization\\s*[:=]\\s*(?:Bearer|Basic)\\s+|(?:Bearer|Basic)\\s+)[A-Za-z0-9._~+/=-]{6,}");
    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
            "(?i)([\"']?(?:aws_?secret_?access_?key|aws_?access_?key_?id|aws_?session_?token"
                    + "|secret_?access_?key|access_?key_?id|session_?token|security_?token"
                    + "|x-amz-security-token|x-amz-credential|x-amz-signature"
                    + "|authorization|api_?key|client_?secret|private_?key"
                    + "|refresh_?token|access_?token|id_?token|jwt_?secret|external_?id"
                    + "|credentials?|password|passwd|pwd|secret|token)"
                    + "[\"']?\\s*[:=]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s,;}\\]]+)");

    private SensitiveDataSanitizer() {
    }

    public static String sanitizeText(String raw) {
        return sanitizeText(raw, DEFAULT_MAX_LEN);
    }

    public static String sanitizeText(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = ANSI_ESCAPE.matcher(raw).replaceAll("");
        normalized = CONTROL_CHARS.matcher(normalized).replaceAll(" ").trim();
        if (normalized.isEmpty()) {
            return null;
        }
        String redacted = JWT_PATTERN.matcher(normalized).replaceAll("[REDACTED_JWT]");
        redacted = AWS_ACCESS_KEY_ID.matcher(redacted).replaceAll("[REDACTED_AWS_KEY]");
        redacted = AUTH_SCHEME_TOKEN.matcher(redacted).replaceAll("$1[REDACTED]");
        redacted = KEY_VALUE_SECRET.matcher(redacted).replaceAll("$1[REDACTED]");

        int effectiveMax = Math.max(16, maxLen);
        return redacted.length() <= effectiveMax ? redacted : redacted.substring(0, effectiveMax - 3) + "...";
    }

    public static String sanitizeForLog(String raw, int maxLen) {
        String sanitized = sanitizeText(raw, maxLen);
        return sanitized == null ? "" : sanitized;
    }

    public static String sanitizeThrowableSummary(Throwable ex, int maxLen) {
        if (ex == null) {
            return null;
        }
        String type = ex.getClass().getSimpleName();
        String msg = sanitizeText(ex.getMessage(), maxLen);
        if (msg == null || msg.isBlank()) {
            return type;
        }
        if (msg.startsWith(type)) {
            return msg;
        }
        String combined = type + ": " + msg;
        int effectiveMax = Math.max(16, maxLen);
        return combined.length() <= effectiveMax ? combined : combined.substring(0, effectiveMax - 3) + "...";
    }
}
