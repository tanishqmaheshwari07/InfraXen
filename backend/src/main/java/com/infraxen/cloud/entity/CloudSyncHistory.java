package com.infraxen.cloud.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "cloud_sync_history")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CloudSyncHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "cloud_connection_id", nullable = false)
    private UUID cloudConnectionId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "initiated_by_user_id")
    private UUID initiatedByUserId;

    @Column(name = "started_at", nullable = false, updatable = false)
    private OffsetDateTime startedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @Column(name = "sync_status", nullable = false, length = 30)
    private String syncStatus;

    @Column(name = "discovered_count", nullable = false)
    private int discoveredCount = 0;

    @Column(name = "created_count", nullable = false)
    private int createdCount = 0;

    @Column(name = "updated_count", nullable = false)
    private int updatedCount = 0;

    @Column(name = "stale_count", nullable = false)
    private int staleCount = 0;

    @Column(name = "error_summary", length = 500)
    private String errorSummary;

    @PrePersist
    protected void onCreate() {
        if (startedAt == null) {
            startedAt = OffsetDateTime.now();
        }
    }
}
