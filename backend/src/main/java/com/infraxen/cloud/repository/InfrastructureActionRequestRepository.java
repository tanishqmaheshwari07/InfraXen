package com.infraxen.cloud.repository;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface InfrastructureActionRequestRepository
        extends JpaRepository<InfrastructureActionRequest, UUID> {

    Optional<InfrastructureActionRequest> findByIdAndOrganizationId(
            UUID id,
            UUID organizationId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r
            FROM InfrastructureActionRequest r
            WHERE r.id = :id
              AND r.organizationId = :organizationId
            """)
    Optional<InfrastructureActionRequest> findByIdAndOrganizationIdForUpdate(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId
    );

    Optional<InfrastructureActionRequest> findByIdAndOrganizationIdAndCloudConnectionId(
            UUID id,
            UUID organizationId,
            UUID cloudConnectionId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r
            FROM InfrastructureActionRequest r
            WHERE r.id = :id
              AND r.organizationId = :organizationId
              AND r.cloudConnectionId = :cloudConnectionId
            """)
    Optional<InfrastructureActionRequest> findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId
    );

    Page<InfrastructureActionRequest> findAllByOrganizationIdOrderByCreatedAtDesc(
            UUID organizationId,
            Pageable pageable
    );

    Page<InfrastructureActionRequest> findAllByOrganizationIdAndCloudConnectionIdAndApprovalStatusOrderByCreatedAtDesc(
            UUID organizationId,
            UUID cloudConnectionId,
            InfrastructureActionApprovalStatus approvalStatus,
            Pageable pageable
    );

    @Query("""
            SELECT r
            FROM InfrastructureActionRequest r
            WHERE r.organizationId = :organizationId
              AND (:cloudConnectionId IS NULL OR r.cloudConnectionId = :cloudConnectionId)
              AND (:approvalStatus IS NULL OR r.approvalStatus = :approvalStatus)
              AND (:lifecycleStatus IS NULL OR r.lifecycleStatus = :lifecycleStatus)
              AND (:actionType IS NULL OR r.actionType = :actionType)
            """)
    Page<InfrastructureActionRequest> findByOrganizationIdAndFilters(
            @Param("organizationId") UUID organizationId,
            @Param("cloudConnectionId") UUID cloudConnectionId,
            @Param("approvalStatus") InfrastructureActionApprovalStatus approvalStatus,
            @Param("lifecycleStatus") InfrastructureActionLifecycleStatus lifecycleStatus,
            @Param("actionType") InfrastructureActionType actionType,
            Pageable pageable
    );
}
