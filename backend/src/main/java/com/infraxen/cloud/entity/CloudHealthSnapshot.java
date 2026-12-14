package com.infraxen.cloud.entity;

import com.infraxen.cloud.risk.RiskLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "cloud_health_snapshots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CloudHealthSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "cloud_connection_id", nullable = false)
    private UUID cloudConnectionId;

    @Column(name = "sync_run_id", nullable = false, unique = true)
    private UUID syncRunId;

    @Column(name = "recorded_at", nullable = false)
    private OffsetDateTime recordedAt;

    @Column(name = "risk_score", nullable = false)
    private int riskScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "risk_level", nullable = false, length = 20)
    private RiskLevel riskLevel;

    @Column(name = "active_resources_count", nullable = false)
    private long activeResourcesCount;

    @Column(name = "stale_resources_count", nullable = false)
    private long staleResourcesCount;

    @Column(name = "deleted_resources_count", nullable = false)
    private long deletedResourcesCount;

    @Column(name = "active_findings_count", nullable = false)
    private long activeFindingsCount;

    @Column(name = "open_findings_count", nullable = false)
    private long openFindingsCount;

    @Column(name = "acknowledged_findings_count", nullable = false)
    private long acknowledgedFindingsCount;

    @Column(name = "resolved_findings_count", nullable = false)
    private long resolvedFindingsCount;

    @Column(name = "critical_findings_count", nullable = false)
    private long criticalFindingsCount;

    @Column(name = "high_findings_count", nullable = false)
    private long highFindingsCount;

    @Column(name = "medium_findings_count", nullable = false)
    private long mediumFindingsCount;

    @Column(name = "low_findings_count", nullable = false)
    private long lowFindingsCount;

    @Column(name = "info_findings_count", nullable = false)
    private long infoFindingsCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (recordedAt == null) {
            recordedAt = now;
        }
        if (createdAt == null) {
            createdAt = now;
        }
    }
}
