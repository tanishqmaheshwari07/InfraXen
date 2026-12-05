package com.infraxen.cloud.controller;

import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.service.ResourceDiscoveryService;
import com.infraxen.user.entity.User;

import lombok.RequiredArgsConstructor;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/organizations/{organizationId}/cloud-connections/{connectionId}/resources")
@RequiredArgsConstructor
public class CloudResourceController {

    private final ResourceDiscoveryService resourceDiscoveryService;

    @GetMapping
    public List<CloudResource> getResources(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId) {

        if (authenticatedUser == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        return resourceDiscoveryService.discoverResources(
                authenticatedUser.getId(),
                organizationId,
                connectionId
        );
    }
}
