package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.CloudInventoryService;
import com.infraxen.user.entity.User;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * @deprecated Replaced by {@link CloudInventoryController}
 *             ({@code GET /api/v1/organizations/{organizationId}/resources})
 *             for read-only inventory and {@link CloudConnectionController}
 *             ({@code POST /api/v1/organizations/{organizationId}/cloud-connections/{connectionId}/discover})
 *             for asynchronous AWS discovery. Retained as a read-only persisted inventory endpoint.
 */
@Deprecated
@RestController
@RequestMapping("/api/organizations/{organizationId}/cloud-connections/{connectionId}/resources")
@RequiredArgsConstructor
public class CloudResourceController {

    private final CloudInventoryService cloudInventoryService;

    @GetMapping
    public ResponseEntity<PagedResponse<CloudResourceResponse>> getResources(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String provider,
            @RequestParam(required = false) String lifecycleStatus,
            @RequestParam(required = false) Boolean staleOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "discoveredAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        if (authenticatedUser == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        PagedResponse<CloudResourceResponse> response = cloudInventoryService.getConnectionInventory(
                authenticatedUser.getId(),
                organizationId,
                connectionId,
                resourceType,
                region,
                provider,
                lifecycleStatus,
                staleOnly,
                page,
                size,
                sortBy,
                direction
        );

        String successorLink = "</api/v1/organizations/" + organizationId
                + "/resources?cloudConnectionId=" + connectionId + ">; rel=\"successor-version\"";

        return ResponseEntity.ok()
                .header("Deprecation", "true")
                .header("Link", successorLink)
                .body(response);
    }
}
