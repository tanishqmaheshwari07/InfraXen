package com.infraxen.config;

import com.infraxen.cloud.controller.OrganizationActionExecutionController;
import com.infraxen.cloud.service.InfrastructureActionExecutionOrchestrationService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.user.security.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SecurityConfigCorsTest {

    @Test
    void corsPreflightForExecutionEndpointAcceptsIdempotencyKeyWithoutWildcards() throws Exception {
        SecurityConfig securityConfig = new SecurityConfig(
                mock(JwtAuthenticationFilter.class),
                new RestAuthenticationEntryPoint(),
                new RestAccessDeniedHandler()
        );
        ReflectionTestUtils.setField(securityConfig, "allowedOrigins", List.of("http://localhost:5173"));

        CorsConfigurationSource source = securityConfig.corsConfigurationSource();
        CorsConfiguration corsConfig = source.getCorsConfiguration(
                new org.springframework.mock.web.MockHttpServletRequest("OPTIONS", "/api/v1/organizations/1/action-requests/2/execute")
        );
        assertNotNull(corsConfig);
        assertTrue(corsConfig.getAllowedHeaders().containsAll(
                List.of("Authorization", "Content-Type", "X-Organization-Id", "Idempotency-Key")
        ));
        assertFalse(corsConfig.getAllowedOrigins().contains("*"));
        assertTrue(Boolean.TRUE.equals(corsConfig.getAllowCredentials()));

        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new OrganizationActionExecutionController(mock(InfrastructureActionExecutionOrchestrationService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new CorsFilter(source))
                .build();

        mockMvc.perform(options("/api/v1/organizations/{orgId}/action-requests/{reqId}/execute",
                        UUID.randomUUID(), UUID.randomUUID())
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Authorization, Content-Type, Idempotency-Key"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
                .andExpect(header().string("Access-Control-Allow-Headers", containsString("Idempotency-Key")));
    }

    @Test
    void corsPreflightRejectsDisallowedOrigin() throws Exception {
        SecurityConfig securityConfig = new SecurityConfig(
                mock(JwtAuthenticationFilter.class),
                new RestAuthenticationEntryPoint(),
                new RestAccessDeniedHandler()
        );
        ReflectionTestUtils.setField(securityConfig, "allowedOrigins", List.of("http://localhost:5173"));

        CorsConfigurationSource source = securityConfig.corsConfigurationSource();
        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new OrganizationActionExecutionController(mock(InfrastructureActionExecutionOrchestrationService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new CorsFilter(source))
                .build();

        mockMvc.perform(options("/api/v1/organizations/{orgId}/action-requests/{reqId}/execute",
                        UUID.randomUUID(), UUID.randomUUID())
                        .header("Origin", "https://evil.example.com")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Idempotency-Key"))
                .andExpect(status().isForbidden());
    }
}
