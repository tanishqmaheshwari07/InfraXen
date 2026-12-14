package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudHealthSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CloudHealthSnapshotRepository extends JpaRepository<CloudHealthSnapshot, UUID> {

    boolean existsBySyncRunId(UUID syncRunId);

    List<CloudHealthSnapshot> findAllByOrganizationIdOrderByRecordedAtAsc(UUID organizationId);

    List<CloudHealthSnapshot> findAllByOrganizationIdAndCloudConnectionIdOrderByRecordedAtAsc(
            UUID organizationId,
            UUID cloudConnectionId
    );
}
