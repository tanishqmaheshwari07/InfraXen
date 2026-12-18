package com.infraxen.cloud.repository;

import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InfrastructureActionExecutionRepository
        extends JpaRepository<InfrastructureActionExecution, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO infrastructure_action_executions (
                id,
                organization_id,
                cloud_connection_id,
                action_request_id,
                triggered_by_user_id,
                idempotency_key,
                execution_status,
                attempt_count,
                action_type,
                target_resource_id,
                target_external_resource_id,
                target_resource_type,
                aws_account_id,
                aws_region,
                snapshot_version,
                snapshot_digest,
                approved_parameters_snapshot,
                dispatch_status,
                dispatch_attempt_count,
                result_metadata,
                queued_at,
                created_at,
                updated_at
            ) VALUES (
                :id,
                :organizationId,
                :cloudConnectionId,
                :actionRequestId,
                :triggeredByUserId,
                :idempotencyKey,
                :executionStatus,
                :attemptCount,
                :actionType,
                :targetResourceId,
                :targetExternalResourceId,
                :targetResourceType,
                :awsAccountId,
                :awsRegion,
                :snapshotVersion,
                :snapshotDigest,
                CAST(:approvedParametersSnapshotJson AS jsonb),
                :dispatchStatus,
                :dispatchAttemptCount,
                CAST(:resultMetadataJson AS jsonb),
                :queuedAt,
                :createdAt,
                :updatedAt
            )
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertQueuedExecutionIfAbsent(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("actionRequestId") UUID actionRequestId,
            @Param("triggeredByUserId") UUID triggeredByUserId,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("executionStatus") String executionStatus,
            @Param("attemptCount") int attemptCount,
            @Param("actionType") String actionType,
            @Param("targetResourceId") UUID targetResourceId,
            @Param("targetExternalResourceId") String targetExternalResourceId,
            @Param("targetResourceType") String targetResourceType,
            @Param("awsAccountId") String awsAccountId,
            @Param("awsRegion") String awsRegion,
            @Param("snapshotVersion") int snapshotVersion,
            @Param("snapshotDigest") String snapshotDigest,
            @Param("approvedParametersSnapshotJson") String approvedParametersSnapshotJson,
            @Param("dispatchStatus") String dispatchStatus,
            @Param("dispatchAttemptCount") int dispatchAttemptCount,
            @Param("resultMetadataJson") String resultMetadataJson,
            @Param("queuedAt") OffsetDateTime queuedAt,
            @Param("createdAt") OffsetDateTime createdAt,
            @Param("updatedAt") OffsetDateTime updatedAt
    );

    Optional<InfrastructureActionExecution> findByIdAndOrganizationId(
            UUID id,
            UUID organizationId
    );

    Optional<InfrastructureActionExecution> findByIdAndOrganizationIdAndCloudConnectionId(
            UUID id,
            UUID organizationId,
            UUID cloudConnectionId
    );

    @Query("""
            SELECT e.actionRequestId
            FROM InfrastructureActionExecution e
            WHERE e.id = :id
              AND e.organizationId = :organizationId
              AND e.cloudConnectionId = :cloudConnectionId
            """)
    Optional<UUID> findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT e
            FROM InfrastructureActionExecution e
            WHERE e.id = :id
              AND e.organizationId = :organizationId
              AND e.cloudConnectionId = :cloudConnectionId
            """)
    Optional<InfrastructureActionExecution> findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );

    Optional<InfrastructureActionExecution> findByOrganizationIdAndIdempotencyKey(
            UUID organizationId,
            String idempotencyKey
    );

    Optional<InfrastructureActionExecution> findFirstByActionRequestIdAndOrganizationIdAndExecutionStatusIn(
            UUID actionRequestId,
            UUID organizationId,
            Collection<InfrastructureActionExecutionStatus> statuses
    );

    Page<InfrastructureActionExecution> findAllByOrganizationIdAndActionRequestId(
            UUID organizationId,
            UUID actionRequestId,
            Pageable pageable
    );

    @Query("""
            SELECT e
            FROM InfrastructureActionExecution e
            WHERE e.executionStatus = :executionStatus
              AND e.dispatchStatus IN :dispatchStatuses
              AND (e.nextDispatchAttemptAt IS NULL OR e.nextDispatchAttemptAt <= :now)
            ORDER BY e.createdAt ASC
            """)
    List<InfrastructureActionExecution> findRecoverableOutboxExecutions(
            @Param("executionStatus") InfrastructureActionExecutionStatus executionStatus,
            @Param("dispatchStatuses") Collection<String> dispatchStatuses,
            @Param("now") OffsetDateTime now,
            Pageable pageable
    );

    List<InfrastructureActionExecution> findByExecutionStatusAndLeaseExpiresAtLessThanEqual(
            InfrastructureActionExecutionStatus executionStatus,
            OffsetDateTime cutoff
    );

    List<InfrastructureActionExecution> findByExecutionStatusAndLeaseExpiresAtLessThanEqualOrderByLeaseExpiresAtAscIdAsc(
            InfrastructureActionExecutionStatus executionStatus,
            OffsetDateTime cutoff,
            Pageable pageable
    );

    @Query("""
            SELECT e
            FROM InfrastructureActionExecution e
            WHERE e.executionStatus = :executionStatus
              AND e.leaseExpiresAt <= :cutoff
              AND (
                  e.leaseExpiresAt > :cursorLeaseExpiresAt
                  OR (e.leaseExpiresAt = :cursorLeaseExpiresAt AND e.id > :cursorId)
              )
            ORDER BY e.leaseExpiresAt ASC, e.id ASC
            """)
    List<InfrastructureActionExecution> findExpiredLeasesAfterCursor(
            @Param("executionStatus") InfrastructureActionExecutionStatus executionStatus,
            @Param("cutoff") OffsetDateTime cutoff,
            @Param("cursorLeaseExpiresAt") OffsetDateTime cursorLeaseExpiresAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable
    );
}
