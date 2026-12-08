package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudSyncHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CloudSyncHistoryRepository
        extends JpaRepository<CloudSyncHistory, UUID> {

    Page<CloudSyncHistory> findAllByCloudConnectionIdAndOrganizationId(
            UUID cloudConnectionId,
            UUID organizationId,
            Pageable pageable
    );

    Optional<CloudSyncHistory> findByIdAndCloudConnectionIdAndOrganizationId(
            UUID id,
            UUID cloudConnectionId,
            UUID organizationId
    );

    List<CloudSyncHistory> findAllByCloudConnectionIdAndOrganizationIdAndSyncStatusIn(
            UUID cloudConnectionId,
            UUID organizationId,
            Collection<String> syncStatuses
    );
}
