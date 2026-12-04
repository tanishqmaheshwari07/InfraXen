package com.infraxen.organization.controller;

import com.infraxen.organization.dto.AddMemberRequest;
import com.infraxen.organization.dto.OrganizationMemberResponse;
import com.infraxen.organization.dto.OrganizationRequest;
import com.infraxen.organization.dto.OrganizationResponse;
import com.infraxen.organization.dto.OrganizationSwitchResponse;
import com.infraxen.organization.dto.UpdateMemberRoleRequest;
import com.infraxen.organization.service.OrganizationService;
import com.infraxen.user.entity.User;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations")
@RequiredArgsConstructor
public class OrganizationController {

    private final OrganizationService organizationService;

    @PostMapping
    public ResponseEntity<OrganizationResponse> createOrganization(
            @AuthenticationPrincipal User authenticatedUser,
            @Valid @RequestBody OrganizationRequest request) {

        OrganizationResponse response =
                organizationService.createOrganization(requireUserId(authenticatedUser), request);

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrganizationResponse> getOrganizationById(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID id) {

        OrganizationResponse response =
                organizationService.getOrganizationById(requireUserId(authenticatedUser), id);

        return ResponseEntity.ok(response);
    }

    @GetMapping
    public ResponseEntity<List<OrganizationResponse>> getAllOrganizations(
            @AuthenticationPrincipal User authenticatedUser) {

        List<OrganizationResponse> organizations =
                organizationService.getAllOrganizations(requireUserId(authenticatedUser));

        return ResponseEntity.ok(organizations);
    }

    @PostMapping("/{id}/switch")
    public ResponseEntity<OrganizationSwitchResponse> switchOrganization(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID id) {

        OrganizationSwitchResponse response =
                organizationService.switchOrganization(requireUserId(authenticatedUser), id);

        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}/members")
    public ResponseEntity<List<OrganizationMemberResponse>> listMembers(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID id) {

        return ResponseEntity.ok(
                organizationService.listMembers(requireUserId(authenticatedUser), id)
        );
    }

    @PostMapping("/{id}/members")
    public ResponseEntity<OrganizationMemberResponse> addMember(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID id,
            @Valid @RequestBody AddMemberRequest request) {

        OrganizationMemberResponse response =
                organizationService.addMember(requireUserId(authenticatedUser), id, request);

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PatchMapping("/{id}/members/{memberUserId}")
    public ResponseEntity<OrganizationMemberResponse> updateMemberRole(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID id,
            @PathVariable UUID memberUserId,
            @Valid @RequestBody UpdateMemberRoleRequest request) {

        return ResponseEntity.ok(
                organizationService.updateMemberRole(
                        requireUserId(authenticatedUser), id, memberUserId, request)
        );
    }

    @DeleteMapping("/{id}/members/{memberUserId}")
    public ResponseEntity<Void> removeMember(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID id,
            @PathVariable UUID memberUserId) {

        organizationService.removeMember(requireUserId(authenticatedUser), id, memberUserId);
        return ResponseEntity.noContent().build();
    }

    private UUID requireUserId(User authenticatedUser) {
        if (authenticatedUser == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return authenticatedUser.getId();
    }
}
