package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudHealthOverviewResponse;
import com.infraxen.cloud.dto.CloudHealthTrendsResponse;
import com.infraxen.cloud.service.CloudHealthService;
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
@RequestMapping("/api/v1/organizations/{organizationId}/health")
@RequiredArgsConstructor
public class CloudHealthController {

    private final CloudHealthService cloudHealthService;

    @GetMapping
    public CloudHealthOverviewResponse getHealthOverview(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudHealthService.getHealthOverview(
                authenticatedUser.getId(),
                organizationId,
                cloudConnectionId
        );
    }

    @GetMapping("/trends")
    public CloudHealthTrendsResponse getHealthTrends(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false, defaultValue = "30d") String range) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudHealthService.getHealthTrends(
                authenticatedUser.getId(),
                organizationId,
                cloudConnectionId,
                range
        );
    }
}
