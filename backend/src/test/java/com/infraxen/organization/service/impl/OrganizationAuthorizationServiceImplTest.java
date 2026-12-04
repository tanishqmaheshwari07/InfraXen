package com.infraxen.organization.service.impl;

import com.infraxen.organization.entity.OrganizationMembership;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.repository.OrganizationMembershipRepository;
import com.infraxen.organization.security.OrganizationContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrganizationAuthorizationServiceImplTest {

    @Mock
    private OrganizationMembershipRepository membershipRepository;

    @InjectMocks
    private OrganizationAuthorizationServiceImpl authorizationService;

    @Test
    void requireMembership_validMember_returnsContext() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();

        OrganizationMembership membership = new OrganizationMembership();
        membership.setUserId(userId);
        membership.setOrganizationId(orgId);
        membership.setRole(OrganizationRole.MEMBER);

        when(membershipRepository.findByUserIdAndOrganizationId(userId, orgId))
                .thenReturn(Optional.of(membership));

        OrganizationContext context = authorizationService.requireMembership(userId, orgId);

        assertEquals(userId, context.userId());
        assertEquals(orgId, context.organizationId());
        assertEquals(OrganizationRole.MEMBER, context.role());
    }

    @Test
    void requireMembership_nonMember_throwsForbiddenWithoutLeakingExistence() {
        UUID userId = UUID.randomUUID();
        UUID otherOrgId = UUID.randomUUID();

        when(membershipRepository.findByUserIdAndOrganizationId(userId, otherOrgId))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> authorizationService.requireMembership(userId, otherOrgId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertEquals("You do not have access to this organization", ex.getReason());
    }

    @Test
    void requireRole_enforcesHierarchy() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();

        OrganizationMembership membership = new OrganizationMembership();
        membership.setUserId(userId);
        membership.setOrganizationId(orgId);
        membership.setRole(OrganizationRole.ADMIN);

        when(membershipRepository.findByUserIdAndOrganizationId(userId, orgId))
                .thenReturn(Optional.of(membership));

        assertEquals(OrganizationRole.ADMIN,
                authorizationService.requireRole(userId, orgId, OrganizationRole.MEMBER).role());
        assertEquals(OrganizationRole.ADMIN,
                authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN).role());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> authorizationService.requireRole(userId, orgId, OrganizationRole.OWNER)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }
}
