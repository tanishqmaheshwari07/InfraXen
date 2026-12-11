package com.infraxen.cloud.entity;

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
@Table(name = "cloud_findings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CloudFinding {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "cloud_connection_id", nullable = false)
    private UUID cloudConnectionId;

    @Column(name = "resource_id")
    private UUID resourceId;

    @Column(name = "rule_id", nullable = false, length = 100)
    private String ruleId;

    @Column(name = "finding_type", nullable = false, length = 80)
    private String findingType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CloudFindingSeverity severity;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CloudFindingStatus status = CloudFindingStatus.OPEN;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> evidence = Map.of();

    @Column(name = "first_detected_at", nullable = false, updatable = false)
    private OffsetDateTime firstDetectedAt;

    @Column(name = "last_detected_at", nullable = false)
    private OffsetDateTime lastDetectedAt;

    @Column(name = "last_evaluated_at", nullable = false)
    private OffsetDateTime lastEvaluatedAt;

    @Column(name = "resolved_at")
    private OffsetDateTime resolvedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();

        if (status == null) {
            status = CloudFindingStatus.OPEN;
        }
        if (evidence == null) {
            evidence = Map.of();
        }
        if (firstDetectedAt == null) {
            firstDetectedAt = now;
        }
        if (lastDetectedAt == null) {
            lastDetectedAt = firstDetectedAt;
        }
        if (lastEvaluatedAt == null) {
            lastEvaluatedAt = now;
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
