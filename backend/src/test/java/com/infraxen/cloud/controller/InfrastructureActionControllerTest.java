package com.infraxen.cloud.controller;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.dto.InfrastructureActionApprovalDecisionRequest;
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionImpactContext;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ImpactLevel;
import com.infraxen.cloud.service.InfrastructureActionRequestService;
import com.infraxen.cloud.service.InfrastructureActionService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InfrastructureActionControllerTest {

    private MockMvc mockMvc;
    private User authenticatedUser;
    private UUID orgId;
    private UUID connId;
    private UUID resourceId;
    private UUID requestId;
    private boolean returnInvalidRequest;
    private boolean throwForbidden;
    private boolean throwNotFound;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        resourceId = UUID.randomUUID();
        requestId = UUID.randomUUID();
        returnInvalidRequest = false;
        throwForbidden = false;
        throwNotFound = false;

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setName("Engineer");
        authenticatedUser.setEmail("eng@infraxen.io");

        InfrastructureActionService stubService = (userId, organizationId, cloudConnectionId, request) -> {
            if (throwForbidden) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member");
            }
            if (throwNotFound) {
                throw new ResourceNotFoundException("Cloud resource not found in connection");
            }
            if ("UNSUPPORTED".equals(request.actionType())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported action");
            }

            InfrastructureActionStatus status = returnInvalidRequest
                    ? InfrastructureActionStatus.INVALID_REQUEST
                    : InfrastructureActionStatus.VALIDATED_DRY_RUN;

            return new InfrastructureActionPlanResponse(
                    UUID.randomUUID(),
                    organizationId,
                    cloudConnectionId,
                    request.targetResourceId(),
                    "i-0123",
                    "web-01",
                    "EC2_INSTANCE",
                    InfrastructureActionType.STOP_EC2_INSTANCE,
                    status,
                    true,
                    false,
                    true,
                    "ADMIN or OWNER",
                    true,
                    InfrastructureActionApprovalStatus.REQUIRED,
                    "Approval required by policy: action is disruptive.",
                    false,
                    true,
                    false,
                    "Dry-run plan [DRY-RUN ONLY]",
                    "Dry-run only: no AWS API calls, infrastructure mutations, or database writes were performed.",
                    List.of(),
                    returnInvalidRequest ? List.of() : List.of("Would stop instance"),
                    List.of(),
                    List.of("Disruptive operation"),
                    returnInvalidRequest ? List.of("Resource type mismatch") : List.of(),
                    new ActionImpactContext(
                            !returnInvalidRequest,
                            !returnInvalidRequest,
                            returnInvalidRequest ? ImpactLevel.UNKNOWN : ImpactLevel.LOW,
                            returnInvalidRequest ? AnalysisCompleteness.INCOMPLETE : AnalysisCompleteness.COMPLETE,
                            0, 2, false, List.of(), List.of(), List.of()
                    ),
                    OffsetDateTime.now()
            );
        };

        InfrastructureActionRequestService stubRequestService = new InfrastructureActionRequestService() {
            @Override
            public InfrastructureActionRequestResponse createActionRequest(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, InfrastructureActionDryRunRequest request) {
                if (throwForbidden) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin required");
                }
                return sampleRequestResponse(organizationId, cloudConnectionId, InfrastructureActionLifecycleStatus.PLANNED);
            }

            @Override
            public PagedResponse<InfrastructureActionRequestResponse> getActionRequests(
                    UUID userId, UUID organizationId, UUID cloudConnectionId,
                    String approvalStatus, String lifecycleStatus, String actionType,
                    int page, int size, String sortBy, String direction) {
                return new PagedResponse<>(
                        List.of(sampleRequestResponse(
                                organizationId,
                                cloudConnectionId != null ? cloudConnectionId : connId,
                                InfrastructureActionLifecycleStatus.PLANNED
                        )),
                        page, size, 1, 1, true, true, false, false
                );
            }

            @Override
            public InfrastructureActionRequestResponse getActionRequest(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID reqId) {
                if (throwNotFound) {
                    throw new ResourceNotFoundException("Action request not found");
                }
                return sampleRequestResponse(organizationId, cloudConnectionId, InfrastructureActionLifecycleStatus.PLANNED);
            }

            @Override
            public PagedResponse<InfrastructureActionAuditEventResponse> getActionRequestAudit(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID reqId, int page, int size) {
                return new PagedResponse<>(
                        List.of(new InfrastructureActionAuditEventResponse(
                                UUID.randomUUID(), organizationId, reqId, authenticatedUser.getId(),
                                InfrastructureActionAuditEventType.ACTION_REQUEST_CREATED,
                                null, "PLANNED", Map.of("executionSupported", false), OffsetDateTime.now()
                        )),
                        page, size, 1, 1, true, true, false, false
                );
            }

            @Override
            public InfrastructureActionRequestResponse cancelActionRequest(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID reqId) {
                return sampleRequestResponse(organizationId, cloudConnectionId, InfrastructureActionLifecycleStatus.CANCELLED);
            }

            @Override
            public InfrastructureActionRequestResponse decideActionRequestApproval(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID reqId,
                    InfrastructureActionApprovalDecisionRequest decisionRequest) {
                if (throwForbidden) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient role");
                }
                if (throwNotFound) {
                    throw new ResourceNotFoundException("Action request not found");
                }
                InfrastructureActionApprovalStatus status = "APPROVE".equalsIgnoreCase(decisionRequest.decision())
                        ? InfrastructureActionApprovalStatus.APPROVED
                        : InfrastructureActionApprovalStatus.REJECTED;
                return sampleRequestResponse(
                        organizationId, cloudConnectionId, InfrastructureActionLifecycleStatus.PLANNED, status
                );
            }
        };

        mockMvc = MockMvcBuilders
                .standaloneSetup(new InfrastructureActionController(stubService, stubRequestService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void dryRunEndpoint_enforcesAuthValidationTenancyAndReadOnlyResponse() throws Exception {
        String url = "/api/v1/organizations/" + orgId + "/cloud-connections/" + connId + "/actions/dry-run";
        String validBody = """
                {
                  "actionType": "STOP_EC2_INSTANCE",
                  "targetResourceId": "%s",
                  "reason": "Scheduled maintenance check"
                }
                """.formatted(resourceId);

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isUnauthorized());

        authenticate();

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"actionType\":\"UNSUPPORTED\",\"targetResourceId\":\"" + resourceId + "\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.executionSupported").value(false))
                .andExpect(jsonPath("$.approvalRequired").value(true))
                .andExpect(jsonPath("$.approvalStatus").value("REQUIRED"))
                .andExpect(jsonPath("$.status").value("VALIDATED_DRY_RUN"));

        returnInvalidRequest = true;
        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.executionSupported").value(false))
                .andExpect(jsonPath("$.validationErrors[0]").value("Resource type mismatch"));
        returnInvalidRequest = false;

        throwForbidden = true;
        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isForbidden());
        throwForbidden = false;

        throwNotFound = true;
        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isNotFound());
    }

    @Test
    void requestLifecycleEndpoints_enforceAuthCreateRetrieveAuditAndCancel() throws Exception {
        String base = "/api/v1/organizations/" + orgId + "/cloud-connections/" + connId + "/actions/requests";
        String body = """
                {
                  "actionType": "STOP_EC2_INSTANCE",
                  "targetResourceId": "%s"
                }
                """.formatted(resourceId);

        // Unauthenticated -> 401
        mockMvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        authenticate();

        // Create -> 201 PLANNED, dryRun=true, executionSupported=false
        mockMvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lifecycleStatus").value("PLANNED"))
                .andExpect(jsonPath("$.approvalStatus").value("REQUIRED"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.executionSupported").value(false));

        // Get -> 200
        mockMvc.perform(get(base + "/" + requestId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestId").value(requestId.toString()));

        // Audit -> 200 chronological
        mockMvc.perform(get(base + "/" + requestId + "/audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].eventType").value("ACTION_REQUEST_CREATED"))
                .andExpect(jsonPath("$.content[0].newState").value("PLANNED"));

        // Cancel -> 200 CANCELLED
        mockMvc.perform(post(base + "/" + requestId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lifecycleStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.executionSupported").value(false));

        // Cross-tenant / missing -> 404
        throwNotFound = true;
        mockMvc.perform(get(base + "/" + requestId))
                .andExpect(status().isNotFound());
        throwNotFound = false;

        // Approval decision endpoint: missing body -> 400, valid APPROVE -> 200 APPROVED (executionSupported=false)
        mockMvc.perform(post(base + "/" + requestId + "/approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post(base + "/" + requestId + "/approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\",\"reason\":\"Reviewed plan\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.executionSupported").value(false));
    }

    private InfrastructureActionRequestResponse sampleRequestResponse(
            UUID organizationId, UUID cloudConnectionId, InfrastructureActionLifecycleStatus lifecycleStatus) {
        return sampleRequestResponse(
                organizationId, cloudConnectionId, lifecycleStatus, InfrastructureActionApprovalStatus.REQUIRED
        );
    }

    private InfrastructureActionRequestResponse sampleRequestResponse(
            UUID organizationId,
            UUID cloudConnectionId,
            InfrastructureActionLifecycleStatus lifecycleStatus,
            InfrastructureActionApprovalStatus approvalStatus) {
        OffsetDateTime now = OffsetDateTime.now();
        return new InfrastructureActionRequestResponse(
                requestId, organizationId, cloudConnectionId, resourceId, "i-0123", "EC2_INSTANCE",
                InfrastructureActionType.STOP_EC2_INSTANCE, authenticatedUser.getId(),
                lifecycleStatus, InfrastructureActionStatus.VALIDATED_DRY_RUN,
                true, false, true, approvalStatus,
                OrganizationRole.ADMIN, OrganizationRole.ADMIN, true,
                false, true, false, Map.of(), "Summary", "Approval required",
                approvalStatus == InfrastructureActionApprovalStatus.APPROVED ? UUID.randomUUID() : null,
                approvalStatus == InfrastructureActionApprovalStatus.APPROVED ? now : null,
                approvalStatus == InfrastructureActionApprovalStatus.APPROVED ? "Reviewed plan" : null,
                null, now, now
        );
    }

    private void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );
    }
}
