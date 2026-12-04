package com.infraxen.organization.service;

import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;

import java.util.UUID;

public interface OrganizationAuthorizationService {

    OrganizationContext requireMembership(UUID userId, UUID organizationId);

    OrganizationContext requireRole(UUID userId, UUID organizationId, OrganizationRole minimumRole);

    OrganizationContext resolveAndAuthorize(UUID userId, UUID organizationId, OrganizationRole minimumRole);
}
