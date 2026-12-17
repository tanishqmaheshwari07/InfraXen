package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface InfrastructureActionAuditEventRepository
        extends JpaRepository<InfrastructureActionAuditEvent, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO infrastructure_action_audit_events (
                id,
                organization_id,
                action_request_id,
                execution_id,
                dedup_key,
                actor_user_id,
                event_type,
                previous_state,
                new_state,
                event_details,
                created_at
            ) VALUES (
                :id,
                :organizationId,
                :actionRequestId,
                :executionId,
                :dedupKey,
                :actorUserId,
                :eventType,
                :previousState,
                :newState,
                CAST(:eventDetailsJson AS jsonb),
                :createdAt
            )
            ON CONFLICT (organization_id, dedup_key) WHERE dedup_key IS NOT NULL DO NOTHING
            """, nativeQuery = true)
    int insertForOrganizationIdIgnoreDuplicate(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId,
            @Param("actionRequestId") UUID actionRequestId,
            @Param("executionId") UUID executionId,
            @Param("dedupKey") String dedupKey,
            @Param("actorUserId") UUID actorUserId,
            @Param("eventType") String eventType,
            @Param("previousState") String previousState,
            @Param("newState") String newState,
            @Param("eventDetailsJson") String eventDetailsJson,
            @Param("createdAt") OffsetDateTime createdAt
    );

    List<InfrastructureActionAuditEvent> findAllByOrganizationIdAndActionRequestIdOrderByCreatedAtAsc(
            UUID organizationId,
            UUID actionRequestId
    );

    Page<InfrastructureActionAuditEvent> findAllByOrganizationIdAndActionRequestIdOrderByCreatedAtAsc(
            UUID organizationId,
            UUID actionRequestId,
            Pageable pageable
    );

    Page<InfrastructureActionAuditEvent> findAllByOrganizationIdOrderByCreatedAtDesc(
            UUID organizationId,
            Pageable pageable
    );

    Page<InfrastructureActionAuditEvent> findAllByOrganizationIdAndExecutionIdOrderByCreatedAtAsc(
            UUID organizationId,
            UUID executionId,
            Pageable pageable
    );

    boolean existsByOrganizationIdAndDedupKey(
            UUID organizationId,
            String dedupKey
    );
}
