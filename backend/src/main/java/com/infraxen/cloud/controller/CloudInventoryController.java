package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudResourceGraphResponse;
import com.infraxen.cloud.dto.CloudResourceGraphValidationResponse;
import com.infraxen.cloud.dto.CloudResourceRelationshipResponse;
import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.CloudInventoryService;
import com.infraxen.user.entity.User;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/resources")
@RequiredArgsConstructor
public class CloudInventoryController {

    private final CloudInventoryService cloudInventoryService;

    @GetMapping
    public PagedResponse<CloudResourceResponse> getOrganizationInventory(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false) String provider,
            @RequestParam(required = false) String lifecycleStatus,
            @RequestParam(required = false) Boolean staleOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "discoveredAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        return cloudInventoryService.getOrganizationInventory(
                requireUserId(authenticatedUser),
                organizationId,
                resourceType,
                region,
                cloudConnectionId,
                provider,
                lifecycleStatus,
                staleOnly,
                page,
                size,
                sortBy,
                direction
        );
    }

    @GetMapping("/graph")
    public CloudResourceGraphResponse getResourceGraph(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false) String lifecycleStatus,
            @RequestParam(defaultValue = "500") int limit) {

        return cloudInventoryService.getResourceGraph(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                lifecycleStatus,
                limit
        );
    }

    @GetMapping("/graph/validate")
    public CloudResourceGraphValidationResponse validateResourceGraph(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false) String lifecycleStatus) {

        return cloudInventoryService.validateResourceGraph(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                lifecycleStatus
        );
    }

    @GetMapping("/relationships")
    public PagedResponse<CloudResourceRelationshipResponse> getOrganizationRelationships(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false) String relationshipType,
            @RequestParam(required = false) UUID sourceResourceId,
            @RequestParam(required = false) UUID targetResourceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        return cloudInventoryService.getOrganizationRelationships(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                relationshipType,
                sourceResourceId,
                targetResourceId,
                page,
                size,
                sortBy,
                direction
        );
    }

    @GetMapping("/{resourceId}/relationships")
    public PagedResponse<CloudResourceRelationshipResponse> getResourceRelationships(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID resourceId,
            @RequestParam(required = false) String relationshipType,
            @RequestParam(defaultValue = "ALL") String edgeDirection,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        return cloudInventoryService.getResourceRelationships(
                requireUserId(authenticatedUser),
                organizationId,
                resourceId,
                relationshipType,
                edgeDirection,
                page,
                size,
                sortBy,
                direction
        );
    }

    @GetMapping("/{resourceId}")
    public CloudResourceResponse getResourceDetails(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID resourceId) {

        return cloudInventoryService.getResourceDetails(
                requireUserId(authenticatedUser),
                organizationId,
                resourceId
        );
    }

    private UUID requireUserId(User authenticatedUser) {
        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }
        return authenticatedUser.getId();
    }
}
