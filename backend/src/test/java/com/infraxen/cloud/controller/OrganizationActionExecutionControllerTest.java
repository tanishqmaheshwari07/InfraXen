package com.infraxen.cloud.controller;

import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.InfrastructureActionExecutionOrchestrationService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OrganizationActionExecutionControllerTest {

    private MockMvc mockMvc;
    private InfrastructureActionExecutionOrchestrationService orchestrationService;
    private User authenticatedUser;
    private UUID orgId;
    private UUID connId;
    private UUID requestId;
    private UUID executionId;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        orchestrationService = mock(InfrastructureActionExecutionOrchestrationService.class);
        OrganizationActionExecutionController controller =
                new OrganizationActionExecutionController(orchestrationService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        requestId = UUID.randomUUID();
        executionId = UUID.randomUUID();

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setName("Admin User");
        authenticatedUser.setEmail("admin@infraxen.io");
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(post("/api/v1/organizations/{orgId}/action-requests/{reqId}/execute", orgId, requestId)
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmExecution\":true,\"expectedTargetExternalResourceId\":\"i-123\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/organizations/{orgId}/executions/{execId}", orgId, executionId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/organizations/{orgId}/action-requests/{reqId}/executions", orgId, requestId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/organizations/{orgId}/executions/{execId}/reconcile", orgId, executionId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void executeReturns202AcceptedAndPropagatesIdempotencyKey() throws Exception {
        authenticate();
        InfrastructureActionExecutionResponse response = sampleResponse(InfrastructureActionExecutionStatus.QUEUED);
        when(orchestrationService.triggerExecution(
                eq(authenticatedUser.getId()),
                eq(orgId),
                eq(requestId),
                eq("idem-key-123"),
                any(InfrastructureActionExecutionRequest.class)))
                .thenReturn(response);

        mockMvc.perform(post("/api/v1/organizations/{orgId}/action-requests/{reqId}/execute", orgId, requestId)
                        .header("Idempotency-Key", "idem-key-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmExecution\":true,\"expectedTargetExternalResourceId\":\"i-0123456789abcdef0\",\"reason\":\"Approved\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.executionId").value(executionId.toString()))
                .andExpect(jsonPath("$.executionStatus").value("QUEUED"))
                .andExpect(jsonPath("$.idempotencyKey").value("idem-key-123"));
    }

    @Test
    void executeValidatesRequestBodyAndMapsConflictAndForbidden() throws Exception {
        authenticate();

        // confirmExecution=false fails Bean Validation -> 400
        mockMvc.perform(post("/api/v1/organizations/{orgId}/action-requests/{reqId}/execute", orgId, requestId)
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmExecution\":false,\"expectedTargetExternalResourceId\":\"i-123\"}"))
                .andExpect(status().isBadRequest());

        when(orchestrationService.triggerExecution(any(), any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Execution disabled"));

        mockMvc.perform(post("/api/v1/organizations/{orgId}/action-requests/{reqId}/execute", orgId, requestId)
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmExecution\":true,\"expectedTargetExternalResourceId\":\"i-123\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void getExecutionAndHistoryAndReconcileContracts() throws Exception {
        authenticate();
        InfrastructureActionExecutionResponse response = sampleResponse(InfrastructureActionExecutionStatus.SUCCEEDED);

        when(orchestrationService.getExecution(authenticatedUser.getId(), orgId, executionId))
                .thenReturn(response);

        mockMvc.perform(get("/api/v1/organizations/{orgId}/executions/{execId}", orgId, executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionId").value(executionId.toString()))
                .andExpect(jsonPath("$.executionStatus").value("SUCCEEDED"));

        PagedResponse<InfrastructureActionExecutionResponse> page = new PagedResponse<>(
                List.of(response), 0, 10, 1, 1, true, true, false, false
        );
        when(orchestrationService.getRequestExecutions(
                authenticatedUser.getId(), orgId, requestId, 0, 10, "createdAt", "desc"))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/organizations/{orgId}/action-requests/{reqId}/executions", orgId, requestId)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].executionId").value(executionId.toString()))
                .andExpect(jsonPath("$.totalElements").value(1));

        when(orchestrationService.reconcileExecution(authenticatedUser.getId(), orgId, executionId))
                .thenReturn(response);

        mockMvc.perform(post("/api/v1/organizations/{orgId}/executions/{execId}/reconcile", orgId, executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionStatus").value("SUCCEEDED"));

        verify(orchestrationService).reconcileExecution(authenticatedUser.getId(), orgId, executionId);
    }

    @Test
    void memberAttemptingReconciliationReturns403() throws Exception {
        authenticate();
        when(orchestrationService.reconcileExecution(authenticatedUser.getId(), orgId, executionId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization role"));

        mockMvc.perform(post("/api/v1/organizations/{orgId}/executions/{execId}/reconcile", orgId, executionId))
                .andExpect(status().isForbidden());
    }

    @Test
    void crossOrganizationReturns404ForStatusHistoryAndReconciliation() throws Exception {
        authenticate();
        when(orchestrationService.getExecution(authenticatedUser.getId(), orgId, executionId))
                .thenThrow(new ResourceNotFoundException("Infrastructure action execution not found"));
        when(orchestrationService.getRequestExecutions(authenticatedUser.getId(), orgId, requestId, 0, 20, "createdAt", "desc"))
                .thenThrow(new ResourceNotFoundException("Infrastructure action request not found"));
        when(orchestrationService.reconcileExecution(authenticatedUser.getId(), orgId, executionId))
                .thenThrow(new ResourceNotFoundException("Infrastructure action execution not found"));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/executions/{execId}", orgId, executionId))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/organizations/{orgId}/action-requests/{reqId}/executions", orgId, requestId))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/organizations/{orgId}/executions/{execId}/reconcile", orgId, executionId))
                .andExpect(status().isNotFound());
    }

    private void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );
    }

    private InfrastructureActionExecutionResponse sampleResponse(InfrastructureActionExecutionStatus status) {
        OffsetDateTime now = OffsetDateTime.now();
        return new InfrastructureActionExecutionResponse(
                executionId,
                orgId,
                connId,
                requestId,
                authenticatedUser.getId(),
                "idem-key-123",
                InfrastructureActionType.START_EC2_INSTANCE,
                UUID.randomUUID(),
                "i-0123456789abcdef0",
                "EC2_INSTANCE",
                status,
                0,
                null,
                null,
                null,
                Map.of(),
                now,
                null,
                null,
                now,
                now
        );
    }
}
