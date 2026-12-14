package com.infraxen.cloud.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@DynamicUpdate
@Table(
    name = "cloud_connections",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_org_cloud_role",
            columnNames = {"organization_id", "role_arn"}
        )
    },
    indexes = {
        @Index(name = "idx_cloud_connections_organization",
               columnList = "organization_id"),
        @Index(name = "idx_cloud_connections_status",
               columnList = "status")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CloudConnection {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "created_by_user_id", nullable = false)
    private UUID createdByUserId;

    @Column(nullable = false, length = 20)
    private String provider = "AWS";

    @Column(name = "connection_name", nullable = false, length = 100)
    private String connectionName;

    @Column(name = "role_arn", nullable = false, length = 2048)
    private String roleArn;

    @Column(name = "external_id", nullable = false, length = 128)
    private String externalId;

    @Column(nullable = false, length = 50)
    private String region;

    @Column(name = "account_id", length = 12)
    private String accountId;

    @Column(nullable = false, length = 30)
    private String status = "PENDING";

    @Column(name = "last_verified_at")
    private OffsetDateTime lastVerifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    @Column(name = "last_sync_attempt_at")
    private OffsetDateTime lastSyncAttemptAt;

    @Column(name = "last_successful_sync_at")
    private OffsetDateTime lastSuccessfulSyncAt;

    @Column(name = "sync_status", nullable = false, length = 30)
    private String syncStatus = "NEVER_SYNCED";

    @Column(name = "sync_error", length = 500)
    private String syncError;
}