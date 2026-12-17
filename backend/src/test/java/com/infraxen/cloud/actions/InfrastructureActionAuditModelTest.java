package com.infraxen.cloud.actions;

import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionAuditModelTest {

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
    private final InfrastructureActionParameterSanitizer sanitizer = new InfrastructureActionParameterSanitizer();

    @Test
    void sanitizer_stripsSensitiveAndUnknownActionParametersAndRedactsAuditDetails() {
        InfrastructureActionDescriptor sgDesc =
                registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS);

        Map<String, Object> sanitizedParams = sanitizer.sanitizeActionParameters(
                sgDesc,
                Map.of(
                        "ruleAction", "RESTRICT",
                        "cidr", "10.0.0.0/24",
                        "protocol", "tcp",
                        "portRange", "443",
                        "awsSecretAccessKey", "super-secret",
                        "command", "aws ec2 authorize-security-group-ingress",
                        "extraKey", "ignored"
                )
        );

        assertEquals(4, sanitizedParams.size());
        assertEquals("RESTRICT", sanitizedParams.get("ruleAction"));
        assertFalse(sanitizedParams.containsKey("awsSecretAccessKey"));
        assertFalse(sanitizedParams.containsKey("command"));
        assertFalse(sanitizedParams.containsKey("extraKey"));

        // EC2 action has empty allowlist -> always empty map
        InfrastructureActionDescriptor stopDesc =
                registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE);
        assertTrue(sanitizer.sanitizeActionParameters(stopDesc, Map.of("token", "abc")).isEmpty());

        // Audit details redacts sensitive keys even when nested
        Map<String, Object> sanitizedDetails = sanitizer.sanitizeAuditDetails(
                Map.of(
                        "reason", "Reviewed by admin",
                        "api_token", "tok-123",
                        "nested", Map.of("password", "pw-123", "note", "safe")
                )
        );
        assertEquals("Reviewed by admin", sanitizedDetails.get("reason"));
        assertEquals("[REDACTED]", sanitizedDetails.get("api_token"));
        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) sanitizedDetails.get("nested");
        assertEquals("[REDACTED]", nested.get("password"));
        assertEquals("safe", nested.get("note"));
    }

    @Test
    void entities_initializeSafeDefaultsAndTimestamps() {
        InfrastructureActionRequest req = new InfrastructureActionRequest();
        req.setOrganizationId(UUID.randomUUID());
        req.setCloudConnectionId(UUID.randomUUID());
        req.setTargetExternalResourceId("i-0123");
        req.setTargetResourceType("EC2_INSTANCE");
        req.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        req.setRequestedByUserId(UUID.randomUUID());
        req.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        req.setSummary("Dry-run plan");
        req.setMinimumApproverRole(OrganizationRole.ADMIN);
        req.setSanitizedParameters(null);
        req.onCreate();

        assertTrue(req.isDryRun());
        assertFalse(req.isExecutionSupported());
        assertTrue(req.isApprovalRequired());
        assertTrue(req.isSelfApprovalProhibited());
        assertEquals(InfrastructureActionApprovalStatus.REQUIRED, req.getApprovalStatus());
        assertEquals(OrganizationRole.ADMIN, req.getMinimumExecutorRole());
        assertNotNull(req.getSanitizedParameters());
        assertNotNull(req.getCreatedAt());
        assertNotNull(req.getUpdatedAt());

        InfrastructureActionAuditEvent evt = new InfrastructureActionAuditEvent();
        evt.setOrganizationId(req.getOrganizationId());
        evt.setActionRequestId(UUID.randomUUID());
        evt.setEventType(InfrastructureActionAuditEventType.DRY_RUN_VALIDATED);
        evt.setNewState("VALIDATED_DRY_RUN");
        evt.setEventDetails(null);
        evt.onCreate();

        assertNotNull(evt.getEventDetails());
        assertNotNull(evt.getCreatedAt());
    }

    @Test
    void repositories_enforceOrganizationScopedCustomQueries() {
        var reqMethods = Arrays.stream(InfrastructureActionRequestRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .toList();
        assertTrue(reqMethods.contains("findByIdAndOrganizationId"));
        assertTrue(reqMethods.contains("findByIdAndOrganizationIdAndCloudConnectionId"));
        assertTrue(reqMethods.contains("findAllByOrganizationIdOrderByCreatedAtDesc"));
        assertTrue(reqMethods.stream().allMatch(name -> name.contains("OrganizationId")));

        var evtMethods = Arrays.stream(InfrastructureActionAuditEventRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .toList();
        assertTrue(evtMethods.contains("findAllByOrganizationIdAndActionRequestIdOrderByCreatedAtAsc"));
        assertTrue(evtMethods.contains("findAllByOrganizationIdOrderByCreatedAtDesc"));
        assertTrue(evtMethods.stream().allMatch(name -> name.contains("OrganizationId")));
    }
}
