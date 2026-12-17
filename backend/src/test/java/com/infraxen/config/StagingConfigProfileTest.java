package com.infraxen.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StagingConfigProfileTest {

    @Test
    void stagingProfileHasNoLocalCredentialOrLocalhostCorsFallbacksAndDisablesExecution() throws Exception {
        ClassPathResource resource = new ClassPathResource("application-staging.yml");
        assertTrue(resource.exists(), "application-staging.yml must exist");
        String content = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        // Must never contain local dev credentials or localhost CORS fallback
        assertFalse(content.contains("InfraXenLocalDB_2026"));
        assertFalse(content.contains("InfraXenLocalMQ_2026"));
        assertFalse(content.contains("http://localhost:5173"));
        assertFalse(content.contains("show-details: always"));

        // Must require explicit placeholders and keep execution/schedulers disabled
        assertTrue(content.contains("${POSTGRES_PASSWORD}"));
        assertTrue(content.contains("${RABBITMQ_PASSWORD}"));
        assertTrue(content.contains("${JWT_SECRET}"));
        assertTrue(content.contains("${CORS_ALLOWED_ORIGINS}"));
        assertTrue(content.contains("enabled: false"));
        assertTrue(content.contains("outbox-scheduler-enabled: false"));
        assertTrue(content.contains("lease-scheduler-enabled: false"));
    }

    @Test
    void baseApplicationConfigHasNoHardcodedDatabaseOrRabbitMqPasswordFallbacks() throws Exception {
        ClassPathResource resource = new ClassPathResource("application.yml");
        assertTrue(resource.exists(), "application.yml must exist");
        String content = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertFalse(content.contains("InfraXenLocalDB_2026"));
        assertFalse(content.contains("InfraXenLocalMQ_2026"));
        assertTrue(content.contains("${POSTGRES_PASSWORD}"));
        assertTrue(content.contains("${RABBITMQ_PASSWORD}"));
        assertTrue(content.contains("${JWT_SECRET}"));
    }
}
