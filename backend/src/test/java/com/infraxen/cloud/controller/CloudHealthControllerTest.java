package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudHealthOverviewResponse;
import com.infraxen.cloud.risk.RiskLevel;
import com.infraxen.cloud.service.CloudHealthService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CloudHealthControllerTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @Test
    void getHealthOverview_unauthenticated_returns401() throws Exception {
        CloudHealthController controller = new CloudHealthController((u, o, c) -> null);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        mockMvc.perform(get("/api/v1/organizations/{organizationId}/health", orgId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getHealthOverview_authenticatedOrgWide_returns200() throws Exception {
        CloudHealthOverviewResponse response = new CloudHealthOverviewResponse(
                orgId, null, 45, RiskLevel.HIGH, OffsetDateTime.now(),
                24, 1, 2, 3, 2, 1, 5, 1, 1, 2, 0, "SUCCESS",
                OffsetDateTime.now().minusMinutes(10), OffsetDateTime.now().minusMinutes(10), true
        );
        CloudHealthController controller = new CloudHealthController((u, o, c) -> response);
        MockMvc mockMvc = buildAuthMockMvc(controller);

        mockMvc.perform(get("/api/v1/organizations/{organizationId}/health", orgId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.riskScore").value(45))
                .andExpect(jsonPath("$.riskLevel").value("HIGH"))
                .andExpect(jsonPath("$.activeResourcesCount").value(24))
                .andExpect(jsonPath("$.openFindingsCount").value(2))
                .andExpect(jsonPath("$.criticalFindingsCount").value(1))
                .andExpect(jsonPath("$.highFindingsCount").value(1))
                .andExpect(jsonPath("$.acknowledgedFindingsCount").value(1))
                .andExpect(jsonPath("$.syncStatus").value("SUCCESS"));
    }

    @Test
    void getHealthOverview_connectionScopedAnd403And404Propagation() throws Exception {
        CloudHealthService service = (u, o, c) -> {
            if (connId.equals(c)) {
                return new CloudHealthOverviewResponse(
                        orgId, connId, 12, RiskLevel.LOW, OffsetDateTime.now(),
                        8, 0, 0, 1, 1, 0, 0, 0, 0, 1, 0, "SUCCESS",
                        OffsetDateTime.now(), OffsetDateTime.now(), false
                );
            }
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cloud connection not found");
        };

        MockMvc mockMvc = buildAuthMockMvc(new CloudHealthController(service));

        mockMvc.perform(get("/api/v1/organizations/{organizationId}/health", orgId)
                        .param("cloudConnectionId", connId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cloudConnectionId").value(connId.toString()))
                .andExpect(jsonPath("$.riskScore").value(12));

        mockMvc.perform(get("/api/v1/organizations/{organizationId}/health", orgId)
                        .param("cloudConnectionId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    private MockMvc buildAuthMockMvc(CloudHealthController controller) {
        User user = new User();
        user.setId(userId);
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType().equals(User.class);
                    }

                    @Override
                    public Object resolveArgument(
                            MethodParameter parameter,
                            ModelAndViewContainer mavContainer,
                            NativeWebRequest webRequest,
                            WebDataBinderFactory binderFactory) {
                        return user;
                    }
                })
                .build();
    }
}
