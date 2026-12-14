package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.ConnectionRiskSummary;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskCategoryBreakdown;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskDriverItem;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskSeverityBreakdown;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.risk.RiskLevel;
import com.infraxen.cloud.service.CloudRiskScoringService;
import com.infraxen.common.exception.GlobalExceptionHandler;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CloudRiskControllerTest {

    private MockMvc mockMvc;
    private User authenticatedUser;
    private UUID orgId;
    private UUID connectionId;
    private UUID foreignConnectionId;
    private boolean simulateForbidden;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        foreignConnectionId = UUID.randomUUID();
        simulateForbidden = false;

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setName("Member");
        authenticatedUser.setEmail("member@infraxen.io");

        CloudRiskScoringService stubService = (userId, organizationId, connId) -> {
            if (simulateForbidden) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member");
            }
            if (foreignConnectionId.equals(connId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cloud connection not found");
            }
            return new CloudRiskScoreResponse(
                    organizationId,
                    connId,
                    23,
                    RiskLevel.MODERATE,
                    OffsetDateTime.now(),
                    15.0,
                    15.0,
                    1L,
                    1L,
                    0L,
                    2L,
                    Map.of("MEDIUM", new RiskSeverityBreakdown(1L, 0L, 15.0, 15.0)),
                    Map.of("COST_OBSERVATION", new RiskCategoryBreakdown(1L, 15.0)),
                    List.of(new RiskDriverItem(
                            UUID.randomUUID(),
                            connId != null ? connId : connectionId,
                            UUID.randomUUID(),
                            "EBS_POTENTIALLY_UNATTACHED",
                            "COST_OBSERVATION",
                            CloudFindingSeverity.MEDIUM,
                            CloudFindingStatus.OPEN,
                            "Potentially unattached EBS volume",
                            15.0
                    )),
                    List.of(new ConnectionRiskSummary(
                            connId != null ? connId : connectionId,
                            "AWS Prod",
                            23,
                            RiskLevel.MODERATE,
                            1L
                    ))
            );
        };

        CloudRiskController controller = new CloudRiskController(stubService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void getRiskScore_authenticated_returnsScoreAndBreakdown() throws Exception {
        authenticate();

        mockMvc.perform(get("/api/v1/organizations/{orgId}/risk-score", orgId)
                        .param("cloudConnectionId", connectionId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.cloudConnectionId").value(connectionId.toString()))
                .andExpect(jsonPath("$.score").value(23))
                .andExpect(jsonPath("$.riskLevel").value("MODERATE"))
                .andExpect(jsonPath("$.openFindingCount").value(1))
                .andExpect(jsonPath("$.resolvedFindingCount").value(2))
                .andExpect(jsonPath("$.breakdownBySeverity.MEDIUM.effectivePoints").value(15.0))
                .andExpect(jsonPath("$.topRiskDrivers[0].ruleId").value("EBS_POTENTIALLY_UNATTACHED"))
                .andExpect(jsonPath("$.connectionBreakdown[0].connectionName").value("AWS Prod"));
    }

    @Test
    void getRiskScore_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/{orgId}/risk-score", orgId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getRiskScore_nonMember_returns403() throws Exception {
        authenticate();
        simulateForbidden = true;

        mockMvc.perform(get("/api/v1/organizations/{orgId}/risk-score", orgId))
                .andExpect(status().isForbidden());
    }

    @Test
    void getRiskScore_foreignConnection_returns404() throws Exception {
        authenticate();

        mockMvc.perform(get("/api/v1/organizations/{orgId}/risk-score", orgId)
                        .param("cloudConnectionId", foreignConnectionId.toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void getRiskScore_invalidUuid_returns400() throws Exception {
        authenticate();

        mockMvc.perform(get("/api/v1/organizations/not-a-uuid/risk-score"))
                .andExpect(status().isBadRequest());
    }

    private void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, List.of())
        );
    }
}
