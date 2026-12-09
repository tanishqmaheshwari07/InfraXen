package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudResourceRelationship;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CloudResourceRelationshipRepository
        extends JpaRepository<CloudResourceRelationship, UUID> {

    List<CloudResourceRelationship> findAllByOrganizationIdAndCloudConnectionId(
            UUID organizationId,
            UUID cloudConnectionId
    );

    @Query("""
            SELECT rel
            FROM CloudResourceRelationship rel
            WHERE rel.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR rel.cloudConnectionId = :cloudConnectionId)
            ORDER BY rel.createdAt ASC
            """)
    List<CloudResourceRelationship> findAllByOrganizationIdAndOptionalCloudConnectionId(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );

    @Query("""
            SELECT rel
            FROM CloudResourceRelationship rel
            WHERE rel.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR rel.cloudConnectionId = :cloudConnectionId)
              AND rel.sourceResourceId IN :nodeIds
              AND rel.targetResourceId IN :nodeIds
            ORDER BY rel.createdAt ASC
            """)
    List<CloudResourceRelationship> findGraphEdges(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("nodeIds") Collection<UUID> nodeIds
    );
}
