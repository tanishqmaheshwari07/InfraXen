package com.infraxen.cloud.controller;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.dto.InfrastructureActionApprovalDecisionRequest;
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.InfrastructureActionRequestService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OrganizationActionControllerTest {

    private MockMvc mockMvc;
    private User authenticatedUser;
    private UUID orgId;
    private UUID connId;
    private UUID resourceId;
    private UUID requestId;

    private boolean throwForbidden;
    private boolean throwNotFound;
    private boolean returnEmpty;
    private UUID capturedCloudConnectionId;
    private String capturedApprovalStatus;
    private String capturedLifecycleStatus;
    private String capturedActionType;
    private int capturedPage;
    private int capturedSize;
    private String capturedSortBy;
    private String capturedDirection;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        resourceId = UUID.randomUUID();
        requestId = UUID.randomUUID();
        throwForbidden = false;
        throwNotFound = false;
        returnEmpty = false;

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setName("Engineer");
        authenticatedUser.setEmail("eng@infraxen.io");

        InfrastructureActionRequestService stubRequestService = new InfrastructureActionRequestService() {
            @Override
            public InfrastructureActionRequestResponse createActionRequest(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, InfrastructureActionDryRunRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PagedResponse<InfrastructureActionRequestResponse> getActionRequests(
                    UUID userId,
                    UUID organizationId,
                    UUID cloudConnectionId,
                    String approvalStatus,
                    String lifecycleStatus,
                    String actionType,
                    int page,
                    int size,
                    String sortBy,
                    String direction) {
                capturedCloudConnectionId = cloudConnectionId;
                capturedApprovalStatus = approvalStatus;
                capturedLifecycleStatus = lifecycleStatus;
                capturedActionType = actionType;
                capturedPage = page;
                capturedSize = size;
                capturedSortBy = sortBy;
                capturedDirection = direction;

                if (throwForbidden) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of organization");
                }
                if (throwNotFound) {
                    throw new ResourceNotFoundException("Cloud connection not found");
                }
                if ("INVALID_STATUS".equals(approvalStatus) || "password".equals(sortBy)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid query parameter");
                }
                if (returnEmpty) {
                    return new PagedResponse<>(List.of(), page, size, 0, 0, true, true, false, false);
                }

                OffsetDateTime now = OffsetDateTime.now();
                InfrastructureActionRequestResponse item = new InfrastructureActionRequestResponse(
                        requestId,
                        organizationId,
                        cloudConnectionId != null ? cloudConnectionId : connId,
                        resourceId,
                        "i-0123",
                        "EC2_INSTANCE",
                        InfrastructureActionType.STOP_EC2_INSTANCE,
                        authenticatedUser.getId(),
                        InfrastructureActionLifecycleStatus.PLANNED,
                        InfrastructureActionStatus.VALIDATED_DRY_RUN,
                        true,
                        false,
                        true,
                        InfrastructureActionApprovalStatus.REQUIRED,
                        OrganizationRole.ADMIN,
                        OrganizationRole.ADMIN,
                        true,
                        false,
                        true,
                        false,
                        Map.of(),
                        "Stop EC2 instance web-01 [DRY-RUN ONLY]",
                        "Approval required by policy",
                        null,
                        null,
                        null,
                        now.plusHours(24),
                        now,
                        now
                );
                return new PagedResponse<>(List.of(item), page, size, 1, 1, true, true, false, false);
            }

            @Override
            public InfrastructureActionRequestResponse getActionRequest(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID requestId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PagedResponse<InfrastructureActionAuditEventResponse> getActionRequestAudit(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID requestId, int page, int size) {
                throw new UnsupportedOperationException();
            }

            @Override
            public InfrastructureActionRequestResponse cancelActionRequest(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID requestId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public InfrastructureActionRequestResponse decideActionRequestApproval(
                    UUID userId, UUID organizationId, UUID cloudConnectionId, UUID requestId,
                    InfrastructureActionApprovalDecisionRequest request) {
                throw new UnsupportedOperationException();
            }
        };

        mockMvc = MockMvcBuilders
                .standaloneSetup(new OrganizationActionController(stubRequestService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void getActionRequests_requiresAuthAndReturnsOrgScopedPagedRequests() throws Exception {
        String url = "/api/v1/organizations/" + orgId + "/actions/requests";

        mockMvc.perform(get(url))
                .andExpect(status().isUnauthorized());

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        mockMvc.perform(get(url)
                        .param("cloudConnectionId", connId.toString())
                        .param("approvalStatus", "REQUIRED")
                        .param("lifecycleStatus", "PLANNED")
                        .param("actionType", "STOP_EC2_INSTANCE")
                        .param("page", "1")
                        .param("size", "25")
                        .param("sortBy", "updatedAt")
                        .param("direction", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].requestId").value(requestId.toString()))
                .andExpect(jsonPath("$.content[0].organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.content[0].cloudConnectionId").value(connId.toString()))
                .andExpect(jsonPath("$.content[0].approvalStatus").value("REQUIRED"))
                .andExpect(jsonPath("$.content[0].lifecycleStatus").value("PLANNED"))
                .andExpect(jsonPath("$.content[0].dryRun").value(true))
                .andExpect(jsonPath("$.content[0].executionSupported").value(false))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(25));

        assertEquals(connId, capturedCloudConnectionId);
        assertEquals("REQUIRED", capturedApprovalStatus);
        assertEquals("PLANNED", capturedLifecycleStatus);
        assertEquals("STOP_EC2_INSTANCE", capturedActionType);
        assertEquals(1, capturedPage);
        assertEquals(25, capturedSize);
        assertEquals("updatedAt", capturedSortBy);
        assertEquals("asc", capturedDirection);
    }

    @Test
    void getActionRequests_enforcesTenancyValidationAndEmptyState() throws Exception {
        String url = "/api/v1/organizations/" + orgId + "/actions/requests";
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        throwForbidden = true;
        mockMvc.perform(get(url))
                .andExpect(status().isForbidden());
        throwForbidden = false;

        throwNotFound = true;
        mockMvc.perform(get(url).param("cloudConnectionId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        throwNotFound = false;

        mockMvc.perform(get(url).param("approvalStatus", "INVALID_STATUS"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(url).param("sortBy", "password"))
                .andExpect(status().isBadRequest());

        returnEmpty = true;
        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
    }
}
