package com.infraxen.organization.service;

import com.infraxen.organization.dto.AddMemberRequest;
import com.infraxen.organization.dto.OrganizationMemberResponse;
import com.infraxen.organization.dto.OrganizationRequest;
import com.infraxen.organization.dto.OrganizationResponse;
import com.infraxen.organization.dto.OrganizationSwitchResponse;
import com.infraxen.organization.dto.UpdateMemberRoleRequest;

import java.util.List;
import java.util.UUID;

public interface OrganizationService {

    OrganizationResponse createOrganization(UUID userId, OrganizationRequest request);

    OrganizationResponse getOrganizationById(UUID userId, UUID organizationId);

    List<OrganizationResponse> getAllOrganizations(UUID userId);

    OrganizationSwitchResponse switchOrganization(UUID userId, UUID organizationId);

    List<OrganizationMemberResponse> listMembers(UUID userId, UUID organizationId);

    OrganizationMemberResponse addMember(UUID actorUserId, UUID organizationId, AddMemberRequest request);

    OrganizationMemberResponse updateMemberRole(
            UUID actorUserId,
            UUID organizationId,
            UUID targetUserId,
            UpdateMemberRoleRequest request
    );

    void removeMember(UUID actorUserId, UUID organizationId, UUID targetUserId);
}
