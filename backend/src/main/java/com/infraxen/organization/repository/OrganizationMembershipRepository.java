package com.infraxen.organization.repository;

import com.infraxen.organization.entity.OrganizationMembership;
import com.infraxen.organization.entity.OrganizationRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationMembershipRepository
        extends JpaRepository<OrganizationMembership, UUID> {

    Optional<OrganizationMembership> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);

    List<OrganizationMembership> findAllByUserId(UUID userId);

    List<OrganizationMembership> findAllByOrganizationId(UUID organizationId);

    boolean existsByUserIdAndOrganizationId(UUID userId, UUID organizationId);

    long countByOrganizationIdAndRole(UUID organizationId, OrganizationRole role);
}
