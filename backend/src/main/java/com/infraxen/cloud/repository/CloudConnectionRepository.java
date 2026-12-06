package com.infraxen.cloud.repository;

import com.infraxen.cloud.entity.CloudConnection;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT c
            FROM CloudConnection c
            WHERE c.id = :id
              AND c.organizationId = :organizationId
            """)
    Optional<CloudConnection> findByIdAndOrganizationIdForUpdate(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId
    );

    boolean existsByOrganizationIdAndRoleArn(
            UUID organizationId,
            String roleArn
    );
}
