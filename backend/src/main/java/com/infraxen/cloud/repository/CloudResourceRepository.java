package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CloudResourceRepository
        extends JpaRepository<CloudResource, UUID> {

    List<CloudResource> findAllByCloudConnectionId(UUID cloudConnectionId);

    Optional<CloudResource> findByIdAndCloudConnectionId(
            UUID id,
            UUID cloudConnectionId
    );

    List<CloudResource> findAllByCloudConnectionIdAndResourceType(
            UUID cloudConnectionId,
            String resourceType
    );

    boolean existsByCloudConnectionIdAndResourceTypeAndExternalResourceId(
            UUID cloudConnectionId,
            String resourceType,
            String externalResourceId
    );

    Optional<CloudResource> findByCloudConnectionIdAndResourceTypeAndExternalResourceId(
            UUID cloudConnectionId,
            String resourceType,
            String externalResourceId
    );

    @Query(
            value = """
                    SELECT r
                    FROM CloudResource r
                    JOIN CloudConnection c ON r.cloudConnectionId = c.id
                    WHERE c.organizationId = :organizationId
                      AND (:resourceType IS NULL OR r.resourceType = :resourceType)
                      AND (:region IS NULL OR r.region = :region)
                      AND (:cloudConnectionId IS NULL OR r.cloudConnectionId = :cloudConnectionId)
                      AND (:provider IS NULL OR r.provider = :provider)
                      AND (:lifecycleStatus IS NULL OR r.lifecycleStatus = :lifecycleStatus)
                      AND (:staleOnly IS NULL OR :staleOnly = false OR r.lifecycleStatus = 'STALE')
                    """,
            countQuery = """
                    SELECT COUNT(r)
                    FROM CloudResource r
                    JOIN CloudConnection c ON r.cloudConnectionId = c.id
                    WHERE c.organizationId = :organizationId
                      AND (:resourceType IS NULL OR r.resourceType = :resourceType)
                      AND (:region IS NULL OR r.region = :region)
                      AND (:cloudConnectionId IS NULL OR r.cloudConnectionId = :cloudConnectionId)
                      AND (:provider IS NULL OR r.provider = :provider)
                      AND (:lifecycleStatus IS NULL OR r.lifecycleStatus = :lifecycleStatus)
                      AND (:staleOnly IS NULL OR :staleOnly = false OR r.lifecycleStatus = 'STALE')
                    """
    )
    Page<CloudResource> findOrganizationInventory(
            @Param("organizationId") UUID organizationId,
            @Param("resourceType") String resourceType,
            @Param("region") String region,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("provider") String provider,
            @Param("lifecycleStatus") String lifecycleStatus,
            @Param("staleOnly") Boolean staleOnly,
            Pageable pageable
    );

    @Query("""
            SELECT r
            FROM CloudResource r
            JOIN CloudConnection c ON r.cloudConnectionId = c.id
            WHERE r.id = :resourceId
              AND c.organizationId = :organizationId
            """)
    Optional<CloudResource> findByIdAndOrganizationId(
            @Param("resourceId") UUID resourceId,
            @Param("organizationId") UUID organizationId
    );
    @Query("""
            SELECT r.lifecycleStatus, COUNT(r)
            FROM CloudResource r
            JOIN CloudConnection c ON r.cloudConnectionId = c.id
            WHERE c.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR r.cloudConnectionId = :cloudConnectionId)
            GROUP BY r.lifecycleStatus
            """)
    List<Object[]> countGroupedByLifecycleStatus(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );
}
