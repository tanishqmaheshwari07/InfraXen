package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudFindingResponse;
import com.infraxen.cloud.dto.CloudFindingSummaryResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ImpactLevel;
import com.infraxen.cloud.remediation.RemediationPriority;
import com.infraxen.cloud.remediation.RemediationSafetyLevel;
import com.infraxen.cloud.remediation.RemediationStepType;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.service.CloudFindingsService;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CloudFindingsControllerTest {

    private MockMvc mockMvc;
    private User authenticatedUser;
    private UUID orgId;
    private UUID connectionId;
    private UUID findingId;
    private CloudFindingResponse sampleFinding;
    private boolean simulateForbiddenOnPatch;
    private boolean simulateNotFoundOnDetail;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        findingId = UUID.randomUUID();
        simulateForbiddenOnPatch = false;
        simulateNotFoundOnDetail = false;

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setName("Admin");
        authenticatedUser.setEmail("admin@infraxen.io");

        OffsetDateTime now = OffsetDateTime.now();
        sampleFinding = new CloudFindingResponse(
                findingId,
                orgId,
                connectionId,
                UUID.randomUUID(),
                "EBS_POTENTIALLY_UNATTACHED",
                "COST_OBSERVATION",
                CloudFindingSeverity.MEDIUM,
                "Potentially unattached EBS volume",
                "Volume is available",
                CloudFindingStatus.OPEN,
                Map.of("volumeId", "vol-123"),
                now,
                now,
                now,
                null,
                now,
                now
        );

        CloudFindingsService stubService = new CloudFindingsService() {
            @Override
            public PagedResponse<CloudFindingResponse> getFindings(
                    UUID userId, UUID organizationId, UUID connId, UUID resourceId,
                    String severity, String status, String findingType, String ruleId,
                    int page, int size, String sortBy, String direction) {
                if ("INVALID".equalsIgnoreCase(severity)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid severity filter");
                }
                return new PagedResponse<>(List.of(sampleFinding), 0, 20, 1, 1, true, true, false, false);
            }

            @Override
            public CloudFindingResponse getFindingDetails(UUID userId, UUID organizationId, UUID fId) {
                if (simulateNotFoundOnDetail) {
                    throw new ResourceNotFoundException("Cloud finding not found");
                }
                return sampleFinding;
            }

            @Override
            public CloudFindingResponse updateFindingStatus(
                    UUID userId, UUID organizationId, UUID fId, String targetStatus) {
                if (simulateForbiddenOnPatch) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization permissions");
                }
                if ("BAD".equals(targetStatus)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid finding status");
                }
                return new CloudFindingResponse(
                        sampleFinding.id(), sampleFinding.organizationId(), sampleFinding.cloudConnectionId(),
                        sampleFinding.resourceId(), sampleFinding.ruleId(), sampleFinding.findingType(),
                        sampleFinding.severity(), sampleFinding.title(), sampleFinding.description(),
                        CloudFindingStatus.valueOf(targetStatus), sampleFinding.evidence(),
                        sampleFinding.firstDetectedAt(), sampleFinding.lastDetectedAt(),
                        sampleFinding.lastEvaluatedAt(), null,
                        sampleFinding.createdAt(), sampleFinding.updatedAt()
                );
            }

            @Override
            public CloudFindingSummaryResponse getFindingsSummary(
                    UUID userId, UUID organizationId, UUID connId) {
                return new CloudFindingSummaryResponse(
                        organizationId,
                        connId,
                        2L,
                        Map.of("OPEN", 1L, "ACKNOWLEDGED", 1L, "RESOLVED", 0L),
                        Map.of("INFO", 0L, "LOW", 0L, "MEDIUM", 2L, "HIGH", 0L, "CRITICAL", 0L)
                );
            }

            @Override
            public RemediationRecommendationResponse getFindingRemediation(
                    UUID userId, UUID organizationId, UUID fId) {
                if (simulateNotFoundOnDetail) {
                    throw new ResourceNotFoundException("Cloud finding not found");
                }
                if (simulateForbiddenOnPatch) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member");
                }
                return new RemediationRecommendationResponse(
                        fId,
                        sampleFinding.ruleId(),
                        sampleFinding.title(),
                        sampleFinding.findingType(),
                        sampleFinding.severity(),
                        sampleFinding.status(),
                        sampleFinding.resourceId(),
                        sampleFinding.cloudConnectionId(),
                        "Volume is unattached",
                        "Costs money",
                        "Verify ownership before manual action",
                        List.of(new RemediationRecommendationResponse.RemediationStep(
                                1, RemediationStepType.INVESTIGATION, "Check tags", "Inspect tags", false
                        )),
                        RemediationPriority.MEDIUM,
                        RemediationSafetyLevel.HIGH_IMPACT,
                        false,
                        true,
                        "Deleting permanently removes data",
                        List.of("Confirm snapshot"),
                        "Cost eliminated",
                        List.of("Re-run discovery"),
                        false
                );
            }

            @Override
            public RemediationPlanResponse getFindingRemediationPlan(
                    UUID userId, UUID organizationId, UUID fId) {
                if (simulateNotFoundOnDetail) {
                    throw new ResourceNotFoundException("Cloud finding not found");
                }
                if (simulateForbiddenOnPatch) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member");
                }
                return new RemediationPlanResponse(
                        UUID.randomUUID(),
                        fId,
                        sampleFinding.ruleId(),
                        sampleFinding.title(),
                        sampleFinding.findingType(),
                        sampleFinding.severity(),
                        sampleFinding.status(),
                        sampleFinding.resourceId(),
                        sampleFinding.cloudConnectionId(),
                        "Remediation Plan: " + sampleFinding.title(),
                        "Verify ownership before manual action",
                        "Volume is unattached",
                        List.of(new RemediationRecommendationResponse.RemediationStep(
                                1, RemediationStepType.INVESTIGATION, "Check tags", "Inspect tags", false
                        )),
                        List.of("Confirm snapshot"),
                        "Cost eliminated",
                        List.of("Re-run discovery"),
                        RemediationSafetyLevel.HIGH_IMPACT,
                        RemediationPriority.MEDIUM,
                        false,
                        false,
                        true,
                        "Deleting permanently removes data",
                        false
                );
            }

            @Override
            public RemediationImpactResponse getFindingRemediationImpact(
                    UUID userId, UUID organizationId, UUID fId, int maxDepth) {
                if (simulateNotFoundOnDetail) {
                    throw new ResourceNotFoundException("Cloud finding not found");
                }
                if (simulateForbiddenOnPatch) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member");
                }
                return new RemediationImpactResponse(
                        fId,
                        sampleFinding.ruleId(),
                        sampleFinding.resourceId(),
                        sampleFinding.cloudConnectionId(),
                        "vol-123",
                        "EBS_VOLUME",
                        "vol-123",
                        OffsetDateTime.now(),
                        maxDepth,
                        0,
                        0,
                        List.of(),
                        List.of(),
                        Map.of(),
                        ImpactLevel.LOW,
                        "Isolated volume",
                        AnalysisCompleteness.COMPLETE,
                        false,
                        List.of("Estimate only"),
                        false
                );
            }
        };

        mockMvc = MockMvcBuilders.standaloneSetup(new CloudFindingsController(stubService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @Test
    void endpoints_requireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/summary"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACKNOWLEDGED\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getFindingsDetailAndSummary_returnExpectedDtosAndErrors() throws Exception {
        authenticate();

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings")
                        .param("severity", "MEDIUM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].ruleId").value("EBS_POTENTIALLY_UNATTACHED"))
                .andExpect(jsonPath("$.content[0].severity").value("MEDIUM"))
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings")
                        .param("severity", "INVALID"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(findingId.toString()));

        simulateNotFoundOnDetail = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFindings").value(2))
                .andExpect(jsonPath("$.countsByStatus.OPEN").value(1))
                .andExpect(jsonPath("$.countsBySeverity.MEDIUM").value(2));
    }

    @Test
    void updateFindingStatus_validatesBodyRbacAndUpdatesStatus() throws Exception {
        authenticate();

        mockMvc.perform(patch("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACKNOWLEDGED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"));

        mockMvc.perform(patch("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"\"}"))
                .andExpect(status().isBadRequest());

        simulateForbiddenOnPatch = true;
        mockMvc.perform(patch("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void getFindingRemediation_enforcesAuthMembershipAndReturnsRecommendation() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation"))
                .andExpect(status().isUnauthorized());

        authenticate();

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.findingId").value(findingId.toString()))
                .andExpect(jsonPath("$.ruleId").value("EBS_POTENTIALLY_UNATTACHED"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"))
                .andExpect(jsonPath("$.safetyLevel").value("HIGH_IMPACT"))
                .andExpect(jsonPath("$.executionSupported").value(false));

        simulateNotFoundOnDetail = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation"))
                .andExpect(status().isNotFound());
        simulateNotFoundOnDetail = false;

        simulateForbiddenOnPatch = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation"))
                .andExpect(status().isForbidden());
    }

    @Test
    void getFindingRemediationPlan_enforcesAuthMembershipAndReturnsPlan() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-plan"))
                .andExpect(status().isUnauthorized());

        authenticate();

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-plan"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.findingId").value(findingId.toString()))
                .andExpect(jsonPath("$.ruleId").value("EBS_POTENTIALLY_UNATTACHED"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"))
                .andExpect(jsonPath("$.safetyLevel").value("HIGH_IMPACT"))
                .andExpect(jsonPath("$.executionSupported").value(false))
                .andExpect(jsonPath("$.steps[0].order").value(1));

        simulateNotFoundOnDetail = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-plan"))
                .andExpect(status().isNotFound());
        simulateNotFoundOnDetail = false;

        simulateForbiddenOnPatch = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-plan"))
                .andExpect(status().isForbidden());
    }

    @Test
    void getFindingRemediationImpact_enforcesAuthMembershipAndReturnsImpact() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-impact"))
                .andExpect(status().isUnauthorized());

        authenticate();

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-impact")
                        .param("maxDepth", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.findingId").value(findingId.toString()))
                .andExpect(jsonPath("$.maxTraversalDepth").value(3))
                .andExpect(jsonPath("$.impactScope").value("LOW"))
                .andExpect(jsonPath("$.completeness").value("COMPLETE"))
                .andExpect(jsonPath("$.executionSupported").value(false));

        simulateNotFoundOnDetail = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-impact"))
                .andExpect(status().isNotFound());
        simulateNotFoundOnDetail = false;

        simulateForbiddenOnPatch = true;
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/findings/" + findingId + "/remediation-impact"))
                .andExpect(status().isForbidden());
    }

    private void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );
    }
}
