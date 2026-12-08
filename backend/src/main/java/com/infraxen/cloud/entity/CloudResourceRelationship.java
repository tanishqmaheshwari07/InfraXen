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
    name = "cloud_resource_relationships",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_crr_edge",
        columnNames = {
            "cloud_connection_id",
            "source_resource_id",
            "target_resource_id",
            "relationship_type"
        }
    )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CloudResourceRelationship {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "cloud_connection_id", nullable = false)
    private UUID cloudConnectionId;

    @Column(name = "source_resource_id", nullable = false)
    private UUID sourceResourceId;

    @Column(name = "target_resource_id", nullable = false)
    private UUID targetResourceId;

    @Column(name = "relationship_type", nullable = false, length = 50)
    private String relationshipType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> metadata = Map.of();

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
}
