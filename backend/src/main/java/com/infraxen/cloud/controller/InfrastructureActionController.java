package com.infraxen.cloud.controller;

import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.dto.InfrastructureActionApprovalDecisionRequest;
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.InfrastructureActionRequestService;
import com.infraxen.cloud.service.InfrastructureActionService;
import com.infraxen.user.entity.User;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/cloud-connections/{cloudConnectionId}/actions")
@RequiredArgsConstructor
public class InfrastructureActionController {

    private final InfrastructureActionService infrastructureActionService;
    private final InfrastructureActionRequestService infrastructureActionRequestService;

    @PostMapping("/dry-run")
    public ResponseEntity<InfrastructureActionPlanResponse> dryRunAction(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID cloudConnectionId,
            @Valid @RequestBody InfrastructureActionDryRunRequest request) {

        InfrastructureActionPlanResponse response = infrastructureActionService.dryRunAction(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                request
        );

        if (response.status() == InfrastructureActionStatus.INVALID_REQUEST) {
            return ResponseEntity.badRequest().body(response);
        }

        return ResponseEntity.ok(response);
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public InfrastructureActionRequestResponse createActionRequest(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID cloudConnectionId,
            @Valid @RequestBody InfrastructureActionDryRunRequest request) {

        return infrastructureActionRequestService.createActionRequest(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                request
        );
    }

    @GetMapping("/requests/{requestId}")
    public InfrastructureActionRequestResponse getActionRequest(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID cloudConnectionId,
            @PathVariable UUID requestId) {

        return infrastructureActionRequestService.getActionRequest(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                requestId
        );
    }

    @GetMapping("/requests/{requestId}/audit")
    public PagedResponse<InfrastructureActionAuditEventResponse> getActionRequestAudit(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID cloudConnectionId,
            @PathVariable UUID requestId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        return infrastructureActionRequestService.getActionRequestAudit(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                requestId,
                page,
                size
        );
    }

    @PostMapping("/requests/{requestId}/cancel")
    public InfrastructureActionRequestResponse cancelActionRequest(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID cloudConnectionId,
            @PathVariable UUID requestId) {

        return infrastructureActionRequestService.cancelActionRequest(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                requestId
        );
    }

    @PostMapping("/requests/{requestId}/approval")
    public InfrastructureActionRequestResponse decideActionRequestApproval(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID cloudConnectionId,
            @PathVariable UUID requestId,
            @Valid @RequestBody InfrastructureActionApprovalDecisionRequest request) {

        return infrastructureActionRequestService.decideActionRequestApproval(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                requestId,
                request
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
