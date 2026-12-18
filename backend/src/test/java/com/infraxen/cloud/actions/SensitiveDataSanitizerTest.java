package com.infraxen.cloud.actions;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveDataSanitizerTest {

    @Test
    void sanitizeTextRedactsSecretsTokensKeysAndControlCharactersWhilePreservingDiagnostics() {
        String raw = "AWS STS error HTTP 403 InvalidClientTokenId for i-0123456789abcdef0:\r\n"
                + "aws_access_key_id=AKIAIOSFODNN7EXAMPLE aws_secret_access_key=wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY "
                + "sessionToken=\"IQoJb3JpZ2luX2VjECa/\" "
                + "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.signaturevalue123 "
                + "password=SuperSecretPassword! X-Amz-Security-Token=FwoGZXIvYXdzEBY= "
                + "temporaryKey=ASIA1234567890ABCDEF";

        String sanitized = SensitiveDataSanitizer.sanitizeText(raw, 500);
        assertNotNull(sanitized);

        // Secrets redacted
        assertFalse(sanitized.contains("AKIAIOSFODNN7EXAMPLE"));
        assertFalse(sanitized.contains("wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY"));
        assertFalse(sanitized.contains("IQoJb3JpZ2luX2VjECa/"));
        assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertFalse(sanitized.contains("SuperSecretPassword!"));
        assertFalse(sanitized.contains("FwoGZXIvYXdzEBY="));
        assertFalse(sanitized.contains("ASIA1234567890ABCDEF"));

        // CRLF log injection removed
        assertFalse(sanitized.contains("\n"));
        assertFalse(sanitized.contains("\r"));

        // Useful diagnostics preserved
        assertTrue(sanitized.contains("HTTP 403"));
        assertTrue(sanitized.contains("InvalidClientTokenId"));
        assertTrue(sanitized.contains("i-0123456789abcdef0"));
        assertTrue(sanitized.contains("[REDACTED]"));
    }

    @Test
    void sanitizeForLogReturnsEmptyForBlankInputAndStripsAnsiAndNewlines() {
        assertEquals("", SensitiveDataSanitizer.sanitizeForLog("   ", 100));
        assertNull(SensitiveDataSanitizer.sanitizeText("\r\n\t", 100));

        String injected = "worker-1\nINFO FakeLogEntry password=letmein\u001B[31m";
        String cleaned = SensitiveDataSanitizer.sanitizeForLog(injected, 120);
        assertFalse(cleaned.contains("\n"));
        assertFalse(cleaned.contains("\u001B"));
        assertFalse(cleaned.contains("letmein"));
        assertTrue(cleaned.contains("worker-1"));
    }

    @Test
    void sanitizeAuditDetailsRedactsSensitiveKeysAndEmbeddedValuesInNestedMaps() {
        InfrastructureActionParameterSanitizer sanitizer = new InfrastructureActionParameterSanitizer();
        Map<String, Object> raw = Map.of(
                "failureSummary", "Failed calling STS with Bearer abcdef123456 and secret=mySecretVal",
                "credentials", "raw-credentials",
                "nested", Map.of(
                        "reason", "X-Amz-Signature=deadbeef1234",
                        "awsSecretAccessKey", "very-secret-key"
                )
        );

        Map<String, Object> sanitized = sanitizer.sanitizeAuditDetails(raw);
        assertEquals("[REDACTED]", sanitized.get("credentials"));
        String summary = (String) sanitized.get("failureSummary");
        assertFalse(summary.contains("abcdef123456"));
        assertFalse(summary.contains("mySecretVal"));
        assertTrue(summary.contains("[REDACTED]"));

        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) sanitized.get("nested");
        assertEquals("[REDACTED]", nested.get("awsSecretAccessKey"));
        String reason = (String) nested.get("reason");
        assertFalse(reason.contains("deadbeef1234"));
        assertTrue(reason.contains("[REDACTED]"));
    }

    @Test
    void sanitizeTextRedactsExternalIdVariants() {
        String raw = "AssumeRole failed externalId=ext-secret-123 external_id=\"ext-secret-456\" "
                + "'externalId': 'ext-secret-789' status=AccessDenied";

        String sanitized = SensitiveDataSanitizer.sanitizeText(raw, 500);
        assertNotNull(sanitized);
        assertFalse(sanitized.contains("ext-secret-123"));
        assertFalse(sanitized.contains("ext-secret-456"));
        assertFalse(sanitized.contains("ext-secret-789"));
        assertTrue(sanitized.contains("AccessDenied"));
        assertTrue(sanitized.contains("[REDACTED]"));
    }
}
