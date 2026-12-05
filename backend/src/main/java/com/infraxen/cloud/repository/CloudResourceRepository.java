
package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudResource;
import org.springframework.data.jpa.repository.JpaRepository;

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
}