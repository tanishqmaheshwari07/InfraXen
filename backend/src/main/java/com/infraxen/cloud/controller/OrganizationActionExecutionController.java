package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.InfrastructureActionExecutionOrchestrationService;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}")
@RequiredArgsConstructor
public class OrganizationActionExecutionController {

    private final InfrastructureActionExecutionOrchestrationService executionOrchestrationService;

    @PostMapping("/action-requests/{requestId}/execute")
    public ResponseEntity<InfrastructureActionExecutionResponse> executeActionRequest(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID requestId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody InfrastructureActionExecutionRequest request) {

        InfrastructureActionExecutionResponse response = executionOrchestrationService.triggerExecution(
                requireUserId(authenticatedUser),
                organizationId,
                requestId,
                idempotencyKey,
                request
        );
        return ResponseEntity.accepted().body(response);
    }

    @GetMapping("/executions/{executionId}")
    public InfrastructureActionExecutionResponse getExecution(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID executionId) {

        return executionOrchestrationService.getExecution(
                requireUserId(authenticatedUser),
                organizationId,
                executionId
        );
    }

    @GetMapping("/action-requests/{requestId}/executions")
    public PagedResponse<InfrastructureActionExecutionResponse> getRequestExecutions(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID requestId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        return executionOrchestrationService.getRequestExecutions(
                requireUserId(authenticatedUser),
                organizationId,
                requestId,
                page,
                size,
                sortBy,
                direction
        );
    }

    @PostMapping("/executions/{executionId}/reconcile")
    public InfrastructureActionExecutionResponse reconcileExecution(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID executionId) {

        return executionOrchestrationService.reconcileExecution(
                requireUserId(authenticatedUser),
                organizationId,
                executionId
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
