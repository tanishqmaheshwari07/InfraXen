package com.infraxen.organization.security;

import com.infraxen.organization.entity.OrganizationRole;

import java.util.UUID;

public record OrganizationContext(
        UUID userId,
        UUID organizationId,
        OrganizationRole role
) {

    public boolean hasAtLeast(OrganizationRole minimumRole) {
        return role.hasAtLeast(minimumRole);
    }
}
