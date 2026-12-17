package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.InfrastructureActionRequestService;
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
@RequestMapping("/api/v1/organizations/{organizationId}/actions")
@RequiredArgsConstructor
public class OrganizationActionController {

    private final InfrastructureActionRequestService infrastructureActionRequestService;

    @GetMapping("/requests")
    public PagedResponse<InfrastructureActionRequestResponse> getActionRequests(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false) String approvalStatus,
            @RequestParam(required = false) String lifecycleStatus,
            @RequestParam(required = false) String actionType,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        return infrastructureActionRequestService.getActionRequests(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                approvalStatus,
                lifecycleStatus,
                actionType,
                page,
                size,
                sortBy,
                direction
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
