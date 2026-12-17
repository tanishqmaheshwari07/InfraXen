package com.infraxen.cloud.entity;

import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "infrastructure_action_executions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class InfrastructureActionExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "cloud_connection_id", nullable = false, updatable = false)
    private UUID cloudConnectionId;

    @Column(name = "action_request_id", nullable = false, updatable = false)
    private UUID actionRequestId;

    @Column(name = "triggered_by_user_id", nullable = false, updatable = false)
    private UUID triggeredByUserId;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "execution_status", nullable = false, length = 30)
    private InfrastructureActionExecutionStatus executionStatus = InfrastructureActionExecutionStatus.QUEUED;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, updatable = false, length = 80)
    private InfrastructureActionType actionType;

    @Column(name = "target_resource_id", updatable = false)
    private UUID targetResourceId;

    @Column(name = "target_external_resource_id", nullable = false, updatable = false, length = 255)
    private String targetExternalResourceId;

    @Column(name = "target_resource_type", nullable = false, updatable = false, length = 50)
    private String targetResourceType;

    @Column(name = "aws_account_id", updatable = false, length = 12)
    private String awsAccountId;

    @Column(name = "aws_region", nullable = false, updatable = false, length = 50)
    private String awsRegion;

    @Column(name = "snapshot_version", nullable = false, updatable = false)
    private int snapshotVersion = 1;

    @Column(name = "snapshot_digest", nullable = false, updatable = false, length = 64)
    private String snapshotDigest;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "approved_parameters_snapshot", nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> approvedParametersSnapshot = Map.of();

    @Column(name = "worker_id", length = 128)
    private String workerId;

    @Column(name = "lease_expires_at")
    private OffsetDateTime leaseExpiresAt;

    @Column(name = "dispatch_status", nullable = false, length = 30)
    private String dispatchStatus = "PENDING";

    @Column(name = "dispatched_at")
    private OffsetDateTime dispatchedAt;

    @Column(name = "executor_dispatched_at")
    private OffsetDateTime executorDispatchedAt;

    @Column(name = "last_dispatch_error", length = 500)
    private String lastDispatchError;

    @Column(name = "dispatch_attempt_count", nullable = false)
    private int dispatchAttemptCount = 0;

    @Column(name = "next_dispatch_attempt_at")
    private OffsetDateTime nextDispatchAttemptAt;

    @Column(name = "verification_status", length = 60)
    private String verificationStatus;

    @Column(name = "failure_code", length = 80)
    private String failureCode;

    @Column(name = "failure_message", length = 500)
    private String failureMessage;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result_metadata", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> resultMetadata = Map.of();

    @Column(name = "queued_at", nullable = false, updatable = false)
    private OffsetDateTime queuedAt;

    @Column(name = "started_at")
    private OffsetDateTime startedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (executionStatus == null) {
            executionStatus = InfrastructureActionExecutionStatus.QUEUED;
        }
        if (approvedParametersSnapshot == null) {
            approvedParametersSnapshot = Map.of();
        }
        if (resultMetadata == null) {
            resultMetadata = Map.of();
        }
        if (queuedAt == null) {
            queuedAt = now;
        }
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
