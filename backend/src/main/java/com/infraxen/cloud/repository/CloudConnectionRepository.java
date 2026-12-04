
package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudConnection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CloudConnectionRepository
        extends JpaRepository<CloudConnection, UUID> {

    List<CloudConnection> findAllByOrganizationId(UUID organizationId);

    Optional<CloudConnection> findByIdAndOrganizationId(
            UUID id,
            UUID organizationId
    );

    boolean existsByOrganizationIdAndRoleArn(
            UUID organizationId,
            String roleArn
    );
}
