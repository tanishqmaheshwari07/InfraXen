
package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.user.entity.User;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/cloud-connections")
@RequiredArgsConstructor
public class CloudConnectionController {

    private final CloudConnectionService cloudConnectionService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CloudConnectionResponse createConnection(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @Valid @RequestBody CreateCloudConnectionRequest request) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudConnectionService.createConnection(
                authenticatedUser.getId(),
                organizationId,
                request
        );
    }

    @GetMapping
    public List<CloudConnectionResponse> getConnections(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudConnectionService.getConnections(
                authenticatedUser.getId(),
                organizationId
        );
    }

    @PostMapping("/{connectionId}/verify")
    public CloudConnectionResponse verifyConnection(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudConnectionService.verifyConnection(
                authenticatedUser.getId(),
                organizationId,
                connectionId
        );
    }
}
