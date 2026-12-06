
package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.AsyncCloudDiscoveryResponse;
import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CloudConnectionSetupResponse;
import com.infraxen.cloud.dto.CloudConnectionSyncStatusResponse;
import com.infraxen.cloud.dto.CloudSyncHistoryResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.AsyncCloudDiscoveryService;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.user.entity.User;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/cloud-connections")
@RequiredArgsConstructor
public class CloudConnectionController {

    private final CloudConnectionService cloudConnectionService;
    private final AsyncCloudDiscoveryService asyncCloudDiscoveryService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CloudConnectionSetupResponse createConnection(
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

    @PostMapping("/{connectionId}/discover")
    public ResponseEntity<AsyncCloudDiscoveryResponse> discoverResources(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        AsyncCloudDiscoveryResponse response = asyncCloudDiscoveryService.enqueueDiscovery(
                authenticatedUser.getId(),
                organizationId,
                connectionId
        );

        return ResponseEntity.accepted().body(response);
    }

    @GetMapping("/{connectionId}/sync-status")
    public CloudConnectionSyncStatusResponse getSyncStatus(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudConnectionService.getSyncStatus(
                authenticatedUser.getId(),
                organizationId,
                connectionId
        );
    }

    @GetMapping("/{connectionId}/sync-history")
    public PagedResponse<CloudSyncHistoryResponse> getSyncHistory(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "startedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudConnectionService.getSyncHistory(
                authenticatedUser.getId(),
                organizationId,
                connectionId,
                page,
                size,
                sortBy,
                direction
        );
    }

    @GetMapping("/{connectionId}/sync-history/{syncRunId}")
    public CloudSyncHistoryResponse getSyncRunDetails(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID connectionId,
            @PathVariable UUID syncRunId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudConnectionService.getSyncRunDetails(
                authenticatedUser.getId(),
                organizationId,
                connectionId,
                syncRunId
        );
    }
}
