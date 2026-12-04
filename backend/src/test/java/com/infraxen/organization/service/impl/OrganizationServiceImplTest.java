package com.infraxen.organization.service.impl;

import com.infraxen.organization.dto.AddMemberRequest;
import com.infraxen.organization.dto.OrganizationRequest;
import com.infraxen.organization.dto.OrganizationResponse;
import com.infraxen.organization.dto.OrganizationSwitchResponse;
import com.infraxen.organization.dto.UpdateMemberRoleRequest;
import com.infraxen.organization.entity.Organization;
import com.infraxen.organization.entity.OrganizationMembership;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.repository.OrganizationMembershipRepository;
import com.infraxen.organization.repository.OrganizationRepository;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrganizationServiceImplTest {

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private OrganizationMembershipRepository membershipRepository;

    @Mock
    private OrganizationAuthorizationService authorizationService;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private OrganizationServiceImpl organizationService;

    private User activeUser;

    @BeforeEach
    void setUp() {
        activeUser = new User();
        activeUser.setId(UUID.randomUUID());
        activeUser.setName("Owner User");
        activeUser.setEmail("owner@infraxen.io");
        activeUser.setEnabled(true);
    }

    @Test
    void createOrganization_assignsCreatorAsOwner() {
        OrganizationRequest request = new OrganizationRequest("Acme Cloud");

        when(userRepository.findById(activeUser.getId())).thenReturn(Optional.of(activeUser));
        when(organizationRepository.existsBySlug("acme-cloud")).thenReturn(false);
        when(organizationRepository.save(any(Organization.class))).thenAnswer(invocation -> {
            Organization org = invocation.getArgument(0);
            org.setId(UUID.randomUUID());
            return org;
        });

        OrganizationResponse response = organizationService.createOrganization(activeUser.getId(), request);

        assertEquals("Acme Cloud", response.getName());
        assertEquals("acme-cloud", response.getSlug());

        ArgumentCaptor<OrganizationMembership> captor = ArgumentCaptor.forClass(OrganizationMembership.class);
        verify(membershipRepository).save(captor.capture());
        assertEquals(activeUser.getId(), captor.getValue().getUserId());
        assertEquals(response.getId(), captor.getValue().getOrganizationId());
        assertEquals(OrganizationRole.OWNER, captor.getValue().getRole());
    }

    @Test
    void getAllOrganizations_returnsOnlyUsersOrganizations() {
        UUID orgId = UUID.randomUUID();
        OrganizationMembership membership = new OrganizationMembership();
        membership.setUserId(activeUser.getId());
        membership.setOrganizationId(orgId);
        membership.setRole(OrganizationRole.MEMBER);

        Organization org = new Organization();
        org.setId(orgId);
        org.setName("Tenant A");
        org.setSlug("tenant-a");

        when(membershipRepository.findAllByUserId(activeUser.getId())).thenReturn(List.of(membership));
        when(organizationRepository.findAllById(List.of(orgId))).thenReturn(List.of(org));

        List<OrganizationResponse> results = organizationService.getAllOrganizations(activeUser.getId());

        assertEquals(1, results.size());
        assertEquals(orgId, results.get(0).getId());
        verify(organizationRepository, never()).findAll();
    }

    @Test
    void getOrganizationById_crossTenantDenied_throwsForbidden() {
        UUID foreignOrgId = UUID.randomUUID();
        when(authorizationService.requireMembership(activeUser.getId(), foreignOrgId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this organization"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> organizationService.getOrganizationById(activeUser.getId(), foreignOrgId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void switchOrganization_validMember_returnsRoleFromDatabase() {
        UUID orgId = UUID.randomUUID();
        Organization org = new Organization();
        org.setId(orgId);
        org.setName("Tenant B");
        org.setSlug("tenant-b");

        when(authorizationService.requireMembership(activeUser.getId(), orgId))
                .thenReturn(new OrganizationContext(activeUser.getId(), orgId, OrganizationRole.ADMIN));
        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(org));

        OrganizationSwitchResponse response =
                organizationService.switchOrganization(activeUser.getId(), orgId);

        assertEquals(orgId, response.getOrganizationId());
        assertEquals(OrganizationRole.ADMIN, response.getRole());
    }

    @Test
    void addMember_adminCannotAssignOwnerOrAdminRole_preventsEscalation() {
        UUID orgId = UUID.randomUUID();
        AddMemberRequest request = new AddMemberRequest();
        request.setEmail("target@infraxen.io");
        request.setRole(OrganizationRole.OWNER);

        when(authorizationService.requireRole(activeUser.getId(), orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(activeUser.getId(), orgId, OrganizationRole.ADMIN));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> organizationService.addMember(activeUser.getId(), orgId, request)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(membershipRepository, never()).save(any());
    }

    @Test
    void updateMemberRole_cannotDemoteLastOwner() {
        UUID orgId = UUID.randomUUID();
        OrganizationMembership ownerMembership = new OrganizationMembership();
        ownerMembership.setUserId(activeUser.getId());
        ownerMembership.setOrganizationId(orgId);
        ownerMembership.setRole(OrganizationRole.OWNER);

        UpdateMemberRoleRequest request = new UpdateMemberRoleRequest();
        request.setRole(OrganizationRole.ADMIN);

        when(authorizationService.requireRole(activeUser.getId(), orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(activeUser.getId(), orgId, OrganizationRole.OWNER));
        when(membershipRepository.findByUserIdAndOrganizationId(activeUser.getId(), orgId))
                .thenReturn(Optional.of(ownerMembership));
        when(membershipRepository.countByOrganizationIdAndRole(orgId, OrganizationRole.OWNER))
                .thenReturn(1L);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> organizationService.updateMemberRole(activeUser.getId(), orgId, activeUser.getId(), request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(membershipRepository, never()).save(any());
    }

    @Test
    void removeMember_cannotRemoveLastOwner() {
        UUID orgId = UUID.randomUUID();
        OrganizationMembership ownerMembership = new OrganizationMembership();
        ownerMembership.setUserId(activeUser.getId());
        ownerMembership.setOrganizationId(orgId);
        ownerMembership.setRole(OrganizationRole.OWNER);

        when(authorizationService.requireRole(activeUser.getId(), orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(activeUser.getId(), orgId, OrganizationRole.OWNER));
        when(membershipRepository.findByUserIdAndOrganizationId(activeUser.getId(), orgId))
                .thenReturn(Optional.of(ownerMembership));
        when(membershipRepository.countByOrganizationIdAndRole(orgId, OrganizationRole.OWNER))
                .thenReturn(1L);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> organizationService.removeMember(activeUser.getId(), orgId, activeUser.getId())
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(membershipRepository, never()).delete(any());
    }
}
