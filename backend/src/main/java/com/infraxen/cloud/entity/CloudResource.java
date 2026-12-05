
package com.infraxen.cloud.entity;

import jakarta.persistence.*;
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
@Table(
    name = "cloud_resources",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_cloud_resource_identity",
        columnNames = {
            "cloud_connection_id",
            "resource_type",
            "external_resource_id"
        }
    )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CloudResource {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "cloud_connection_id", nullable = false)
    private UUID cloudConnectionId;

    @Column(nullable = false, length = 20)
    private String provider;

    @Column(name = "resource_type", nullable = false, length = 50)
    private String resourceType;

    @Column(name = "external_resource_id", nullable = false)
    private String externalResourceId;

    @Column(name = "resource_name")
    private String resourceName;

    @Column(nullable = false, length = 50)
    private String region;

    @Column(length = 50)
    private String status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> details = Map.of();

    @Column(name = "discovered_at", nullable = false)
    private OffsetDateTime discoveredAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();

        if (discoveredAt == null) discoveredAt = now;
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}