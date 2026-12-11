package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudResourceRelationship;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    @Query("""
            SELECT rel
            FROM CloudResourceRelationship rel
            WHERE rel.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR rel.cloudConnectionId = :cloudConnectionId)
              AND (:relationshipType IS NULL OR rel.relationshipType = :relationshipType)
              AND (:sourceResourceId IS NULL OR rel.sourceResourceId = :sourceResourceId)
              AND (:targetResourceId IS NULL OR rel.targetResourceId = :targetResourceId)
            """)
    Page<CloudResourceRelationship> findOrganizationRelationships(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("relationshipType") String relationshipType,
            @Param("sourceResourceId") UUID sourceResourceId,
            @Param("targetResourceId") UUID targetResourceId,
            Pageable pageable
    );

    @Query("""
            SELECT rel
            FROM CloudResourceRelationship rel
            WHERE rel.organizationId = :organizationId
              AND (:relationshipType IS NULL OR rel.relationshipType = :relationshipType)
              AND (
                    (:edgeDirection = 'ALL' AND (rel.sourceResourceId = :resourceId OR rel.targetResourceId = :resourceId))
                 OR (:edgeDirection = 'OUTGOING' AND rel.sourceResourceId = :resourceId)
                 OR (:edgeDirection = 'INCOMING' AND rel.targetResourceId = :resourceId)
              )
            """)
    Page<CloudResourceRelationship> findResourceRelationships(
            @Param("organizationId") UUID organizationId,
            @Param("resourceId") UUID resourceId,
            @Param("relationshipType") String relationshipType,
            @Param("edgeDirection") String edgeDirection,
            Pageable pageable
    );
}
