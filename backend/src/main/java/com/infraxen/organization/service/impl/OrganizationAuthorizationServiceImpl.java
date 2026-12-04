package com.infraxen.organization.service.impl;

import com.infraxen.organization.entity.OrganizationMembership;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.repository.OrganizationMembershipRepository;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrganizationAuthorizationServiceImpl implements OrganizationAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(OrganizationAuthorizationServiceImpl.class);

    private final OrganizationMembershipRepository membershipRepository;

    @Override
    @Transactional(readOnly = true)
    public OrganizationContext requireMembership(UUID userId, UUID organizationId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        if (organizationId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Organization ID is required");
        }

        OrganizationMembership membership = membershipRepository
                .findByUserIdAndOrganizationId(userId, organizationId)
                .orElseThrow(() -> {
                    log.warn("SECURITY_EVENT=CROSS_TENANT_ACCESS_DENIED userId={} organizationId={}",
                            userId, organizationId);
                    return new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "You do not have access to this organization"
                    );
                });

        return new OrganizationContext(
                userId,
                organizationId,
                membership.getRole()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationContext requireRole(
            UUID userId,
            UUID organizationId,
            OrganizationRole minimumRole) {

        OrganizationContext context = requireMembership(userId, organizationId);

        if (!context.hasAtLeast(minimumRole)) {
            log.warn("SECURITY_EVENT=INSUFFICIENT_ORG_ROLE userId={} organizationId={} role={} required={}",
                    userId, organizationId, context.role(), minimumRole);
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Insufficient organization permissions"
            );
        }

        return context;
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationContext resolveAndAuthorize(
            UUID userId,
            UUID organizationId,
            OrganizationRole minimumRole) {

        return requireRole(userId, organizationId, minimumRole);
    }
}
