package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CloudFindingRepository extends JpaRepository<CloudFinding, UUID> {

    Optional<CloudFinding> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Optional<CloudFinding> findByIdAndOrganizationIdAndCloudConnectionId(
            UUID id,
            UUID organizationId,
            UUID cloudConnectionId
    );

    @Query("""
            SELECT f
            FROM CloudFinding f
            WHERE f.organizationId = :organizationId
              AND f.cloudConnectionId = :cloudConnectionId
              AND f.resourceId = :resourceId
              AND f.ruleId = :ruleId
              AND f.status IN :activeStatuses
            """)
    Optional<CloudFinding> findActiveResourceFinding(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("resourceId") UUID resourceId,
            @Param("ruleId") String ruleId,
            @Param("activeStatuses") Collection<CloudFindingStatus> activeStatuses
    );

    @Query("""
            SELECT f
            FROM CloudFinding f
            WHERE f.organizationId = :organizationId
              AND f.cloudConnectionId = :cloudConnectionId
              AND f.resourceId IS NULL
              AND f.ruleId = :ruleId
              AND f.status IN :activeStatuses
            """)
    Optional<CloudFinding> findActiveConnectionFinding(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("ruleId") String ruleId,
            @Param("activeStatuses") Collection<CloudFindingStatus> activeStatuses
    );

    List<CloudFinding> findAllByOrganizationIdAndStatusIn(
            UUID organizationId,
            Collection<CloudFindingStatus> statuses
    );

    List<CloudFinding> findAllByOrganizationIdAndCloudConnectionIdAndStatusIn(
            UUID organizationId,
            UUID cloudConnectionId,
            Collection<CloudFindingStatus> statuses
    );

    @Query("""
            SELECT f
            FROM CloudFinding f
            WHERE f.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR f.cloudConnectionId = :cloudConnectionId)
              AND (:resourceId IS NULL OR f.resourceId = :resourceId)
              AND (:status IS NULL OR f.status = :status)
              AND (:severity IS NULL OR f.severity = :severity)
              AND (:findingType IS NULL OR f.findingType = :findingType)
              AND (:ruleId IS NULL OR f.ruleId = :ruleId)
            """)
    Page<CloudFinding> findOrganizationFindings(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("resourceId") UUID resourceId,
            @Param("status") CloudFindingStatus status,
            @Param("severity") CloudFindingSeverity severity,
            @Param("findingType") String findingType,
            @Param("ruleId") String ruleId,
            Pageable pageable
    );

    long countByOrganizationIdAndStatus(UUID organizationId, CloudFindingStatus status);

    long countByOrganizationIdAndCloudConnectionIdAndStatus(
            UUID organizationId,
            UUID cloudConnectionId,
            CloudFindingStatus status
    );

    @Query("""
            SELECT f.status, COUNT(f)
            FROM CloudFinding f
            WHERE f.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR f.cloudConnectionId = :cloudConnectionId)
            GROUP BY f.status
            """)
    List<Object[]> countGroupedByStatus(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );

    @Query("""
            SELECT f.severity, COUNT(f)
            FROM CloudFinding f
            WHERE f.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR f.cloudConnectionId = :cloudConnectionId)
            GROUP BY f.severity
            """)
    List<Object[]> countGroupedBySeverity(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );
}
