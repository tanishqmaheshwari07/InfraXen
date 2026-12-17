package com.infraxen.cloud.entity;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.organization.entity.OrganizationRole;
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
@Table(name = "infrastructure_action_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class InfrastructureActionRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "cloud_connection_id", nullable = false, updatable = false)
    private UUID cloudConnectionId;

    @Column(name = "target_resource_id")
    private UUID targetResourceId;

    @Column(name = "target_external_resource_id", nullable = false, length = 255)
    private String targetExternalResourceId;

    @Column(name = "target_resource_type", nullable = false, length = 50)
    private String targetResourceType;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 80)
    private InfrastructureActionType actionType;

    @Column(name = "requested_by_user_id", nullable = false, updatable = false)
    private UUID requestedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "plan_status", nullable = false, length = 40)
    private InfrastructureActionStatus planStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_status", nullable = false, length = 30)
    private InfrastructureActionLifecycleStatus lifecycleStatus = InfrastructureActionLifecycleStatus.PLANNED;

    @Column(name = "dry_run", nullable = false)
    private boolean dryRun = true;

    @Column(name = "execution_supported", nullable = false)
    private boolean executionSupported = false;

    @Column(name = "approval_required", nullable = false)
    private boolean approvalRequired = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 40)
    private InfrastructureActionApprovalStatus approvalStatus = InfrastructureActionApprovalStatus.REQUIRED;

    @Enumerated(EnumType.STRING)
    @Column(name = "minimum_approver_role", length = 20)
    private OrganizationRole minimumApproverRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "minimum_executor_role", nullable = false, length = 20)
    private OrganizationRole minimumExecutorRole = OrganizationRole.ADMIN;

    @Column(name = "self_approval_prohibited", nullable = false)
    private boolean selfApprovalProhibited = true;

    @Column(nullable = false)
    private boolean destructive = false;

    @Column(nullable = false)
    private boolean disruptive = false;

    @Column(name = "security_sensitive", nullable = false)
    private boolean securitySensitive = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sanitized_parameters", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> sanitizedParameters = Map.of();

    @Column(nullable = false, length = 500)
    private String summary;

    @Column(name = "approval_reason", length = 500)
    private String approvalReason;

    @Column(name = "decided_by_user_id")
    private UUID decidedByUserId;

    @Column(name = "decided_at")
    private OffsetDateTime decidedAt;

    @Column(name = "decision_reason", length = 500)
    private String decisionReason;

    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (sanitizedParameters == null) {
            sanitizedParameters = Map.of();
        }
        if (approvalStatus == null) {
            approvalStatus = InfrastructureActionApprovalStatus.REQUIRED;
        }
        if (lifecycleStatus == null) {
            lifecycleStatus = InfrastructureActionLifecycleStatus.PLANNED;
        }
        if (minimumExecutorRole == null) {
            minimumExecutorRole = OrganizationRole.ADMIN;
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
