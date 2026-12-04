package com.infraxen.organization.service.impl;

import com.infraxen.common.exception.DuplicateResourceException;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.dto.AddMemberRequest;
import com.infraxen.organization.dto.OrganizationMemberResponse;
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
import com.infraxen.organization.service.OrganizationService;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OrganizationServiceImpl implements OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final UserRepository userRepository;

    @Override
    @Transactional
    public OrganizationResponse createOrganization(UUID userId, OrganizationRequest request) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }

        User creator = userRepository.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Authentication required"));

        String name = request.getName().trim();
        String slug = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");

        if (slug.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid organization name");
        }

        if (organizationRepository.existsBySlug(slug)) {
            throw new DuplicateResourceException("Organization with slug '" + slug + "' already exists");
        }

        Organization organization = new Organization();
        organization.setName(name);
        organization.setSlug(slug);

        Organization savedOrganization = organizationRepository.save(organization);

        OrganizationMembership ownerMembership = new OrganizationMembership();
        ownerMembership.setUserId(creator.getId());
        ownerMembership.setOrganizationId(savedOrganization.getId());
        ownerMembership.setRole(OrganizationRole.OWNER);
        membershipRepository.save(ownerMembership);

        return mapToResponse(savedOrganization);
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationResponse getOrganizationById(UUID userId, UUID organizationId) {
        authorizationService.requireMembership(userId, organizationId);

        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Organization not found with ID: " + organizationId)
                );

        return mapToResponse(organization);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrganizationResponse> getAllOrganizations(UUID userId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }

        List<UUID> orgIds = membershipRepository.findAllByUserId(userId)
                .stream()
                .map(OrganizationMembership::getOrganizationId)
                .toList();

        if (orgIds.isEmpty()) {
            return Collections.emptyList();
        }

        return organizationRepository.findAllById(orgIds)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationSwitchResponse switchOrganization(UUID userId, UUID organizationId) {
        OrganizationContext context = authorizationService.requireMembership(userId, organizationId);

        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Organization not found with ID: " + organizationId)
                );

        return OrganizationSwitchResponse.builder()
                .organizationId(organization.getId())
                .name(organization.getName())
                .slug(organization.getSlug())
                .role(context.role())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrganizationMemberResponse> listMembers(UUID userId, UUID organizationId) {
        authorizationService.requireMembership(userId, organizationId);

        List<OrganizationMembership> memberships = membershipRepository.findAllByOrganizationId(organizationId);
        List<UUID> memberUserIds = memberships.stream()
                .map(OrganizationMembership::getUserId)
                .toList();

        Map<UUID, User> usersById = userRepository.findAllById(memberUserIds)
                .stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        return memberships.stream()
                .map(membership -> {
                    User memberUser = usersById.get(membership.getUserId());
                    return mapToMemberResponse(membership, memberUser);
                })
                .toList();
    }

    @Override
    @Transactional
    public OrganizationMemberResponse addMember(
            UUID actorUserId,
            UUID organizationId,
            AddMemberRequest request) {

        OrganizationContext actor = authorizationService.requireRole(
                actorUserId, organizationId, OrganizationRole.ADMIN);

        if (!actor.hasAtLeast(OrganizationRole.OWNER) && request.getRole() != OrganizationRole.MEMBER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only organization owners can assign ADMIN or OWNER roles"
            );
        }

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        User targetUser = userRepository.findByEmailIgnoreCase(email)
                .filter(User::isEnabled)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (membershipRepository.existsByUserIdAndOrganizationId(targetUser.getId(), organizationId)) {
            throw new DuplicateResourceException("User is already a member of this organization");
        }

        OrganizationMembership membership = new OrganizationMembership();
        membership.setUserId(targetUser.getId());
        membership.setOrganizationId(organizationId);
        membership.setRole(request.getRole());

        OrganizationMembership saved = membershipRepository.save(membership);
        return mapToMemberResponse(saved, targetUser);
    }

    @Override
    @Transactional
    public OrganizationMemberResponse updateMemberRole(
            UUID actorUserId,
            UUID organizationId,
            UUID targetUserId,
            UpdateMemberRoleRequest request) {

        OrganizationContext actor = authorizationService.requireRole(
                actorUserId, organizationId, OrganizationRole.ADMIN);

        OrganizationMembership targetMembership = membershipRepository
                .findByUserIdAndOrganizationId(targetUserId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization membership not found"));

        if (!actor.hasAtLeast(OrganizationRole.OWNER)) {
            if (targetMembership.getRole() != OrganizationRole.MEMBER
                    || request.getRole() != OrganizationRole.MEMBER) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Only organization owners can modify ADMIN or OWNER roles"
                );
            }
        }

        if (targetMembership.getRole() == OrganizationRole.OWNER
                && request.getRole() != OrganizationRole.OWNER
                && membershipRepository.countByOrganizationIdAndRole(organizationId, OrganizationRole.OWNER) <= 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Organization must have at least one OWNER"
            );
        }

        targetMembership.setRole(request.getRole());
        OrganizationMembership saved = membershipRepository.save(targetMembership);

        User targetUser = userRepository.findById(targetUserId).orElse(null);
        return mapToMemberResponse(saved, targetUser);
    }

    @Override
    @Transactional
    public void removeMember(UUID actorUserId, UUID organizationId, UUID targetUserId) {
        OrganizationContext actor = authorizationService.requireRole(
                actorUserId, organizationId, OrganizationRole.ADMIN);

        OrganizationMembership targetMembership = membershipRepository
                .findByUserIdAndOrganizationId(targetUserId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization membership not found"));

        if (!actor.hasAtLeast(OrganizationRole.OWNER) && targetMembership.getRole() != OrganizationRole.MEMBER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only organization owners can remove ADMIN or OWNER members"
            );
        }

        if (targetMembership.getRole() == OrganizationRole.OWNER
                && membershipRepository.countByOrganizationIdAndRole(organizationId, OrganizationRole.OWNER) <= 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Organization must have at least one OWNER"
            );
        }

        membershipRepository.delete(targetMembership);
    }

    private OrganizationResponse mapToResponse(Organization organization) {
        return OrganizationResponse.builder()
                .id(organization.getId())
                .name(organization.getName())
                .slug(organization.getSlug())
                .createdAt(organization.getCreatedAt())
                .updatedAt(organization.getUpdatedAt())
                .build();
    }

    private OrganizationMemberResponse mapToMemberResponse(
            OrganizationMembership membership,
            User user) {
        return OrganizationMemberResponse.builder()
                .userId(membership.getUserId())
                .name(user != null ? user.getName() : null)
                .email(user != null ? user.getEmail() : null)
                .role(membership.getRole())
                .joinedAt(membership.getCreatedAt())
                .build();
    }
}
