package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Append-only, tenant-scoped audit emitter for infrastructure action execution lifecycle events.
 * Preserves authenticated human actor IDs when present and uses explicit system actor labels
 * (never synthetic human UUIDs) for asynchronous worker/scheduler transitions.
 * Uses PostgreSQL ON CONFLICT DO NOTHING on (organization_id, dedup_key) so duplicate audit
 * emissions never abort the caller's active PostgreSQL transaction.
 */
@Service
public class ActionExecutionAuditService {

    private final InfrastructureActionAuditEventRepository auditEventRepository;
    private final InfrastructureActionParameterSanitizer parameterSanitizer;
    private final ObjectMapper objectMapper;

    public ActionExecutionAuditService(
            InfrastructureActionAuditEventRepository auditEventRepository,
            InfrastructureActionParameterSanitizer parameterSanitizer) {
        this(auditEventRepository, parameterSanitizer, new ObjectMapper());
    }

    @Autowired
    public ActionExecutionAuditService(
            InfrastructureActionAuditEventRepository auditEventRepository,
            InfrastructureActionParameterSanitizer parameterSanitizer,
            ObjectMapper objectMapper) {
        this.auditEventRepository = auditEventRepository;
        this.parameterSanitizer = parameterSanitizer;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Transactional
    public boolean recordExecutionEvent(
            UUID organizationId,
            UUID actionRequestId,
            UUID executionId,
            UUID actorUserId,
            String systemActor,
            InfrastructureActionAuditEventType eventType,
            String previousState,
            String newState,
            Map<String, Object> rawDetails,
            String dedupKey) {

        if (organizationId == null || actionRequestId == null || executionId == null
                || eventType == null || newState == null || newState.isBlank()) {
            throw new IllegalArgumentException("Execution audit event required fields must not be null");
        }

        String normalizedDedupKey = (dedupKey == null || dedupKey.isBlank()) ? null : truncate(dedupKey.trim(), 160);
        if (normalizedDedupKey != null
                && auditEventRepository.existsByOrganizationIdAndDedupKey(organizationId, normalizedDedupKey)) {
            return false;
        }

        Map<String, Object> details = new LinkedHashMap<>();
        if (rawDetails != null) {
            details.putAll(rawDetails);
        }
        details.put("executionId", executionId.toString());
        details.put("executionSupported", false);
        if (actorUserId == null) {
            details.put("actorType", (systemActor == null || systemActor.isBlank()) ? "SYSTEM_WORKER" : systemActor.trim());
        } else {
            details.put("actorType", "USER");
        }

        Map<String, Object> sanitizedDetails = parameterSanitizer.sanitizeAuditDetails(details);
        String detailsJson;
        try {
            detailsJson = objectMapper.writeValueAsString(sanitizedDetails);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Failed to serialize execution audit details", ex);
        }

        // Conflict-safe insert: ON CONFLICT (organization_id, dedup_key) DO NOTHING prevents
        // PostgreSQL 23505 from aborting the surrounding transaction under concurrent races.
        int inserted = auditEventRepository.insertForOrganizationIdIgnoreDuplicate(
                UUID.randomUUID(),
                organizationId,
                actionRequestId,
                executionId,
                normalizedDedupKey,
                actorUserId,
                eventType.name(),
                truncate(previousState, 40),
                truncate(newState, 40),
                detailsJson,
                OffsetDateTime.now()
        );
        return inserted > 0;
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
