package com.infraxen.organization.controller;

import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.organization.dto.OrganizationResponse;
import com.infraxen.organization.dto.OrganizationSwitchResponse;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationService;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class OrganizationControllerTest {

    private MockMvc mockMvc;

    @Mock
    private OrganizationService organizationService;

    @InjectMocks
    private OrganizationController organizationController;

    private User authenticatedUser;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        mockMvc = MockMvcBuilders.standaloneSetup(organizationController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setEmail("member@infraxen.io");
        authenticatedUser.setEnabled(true);
    }

    @Test
    void getAllOrganizations_authenticated_returnsOnlyUsersOrganizations() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        UUID orgId = UUID.randomUUID();
        when(organizationService.getAllOrganizations(authenticatedUser.getId()))
                .thenReturn(List.of(OrganizationResponse.builder()
                        .id(orgId)
                        .name("Tenant One")
                        .slug("tenant-one")
                        .build()));

        mockMvc.perform(get("/api/v1/organizations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(orgId.toString()))
                .andExpect(jsonPath("$[0].name").value("Tenant One"));
    }

    @Test
    void getOrganizationById_crossTenant_returnsForbidden() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        UUID foreignOrgId = UUID.randomUUID();
        when(organizationService.getOrganizationById(authenticatedUser.getId(), foreignOrgId))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You do not have access to this organization"));

        mockMvc.perform(get("/api/v1/organizations/" + foreignOrgId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void switchOrganization_authenticatedMember_returnsOk() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        UUID orgId = UUID.randomUUID();
        when(organizationService.switchOrganization(authenticatedUser.getId(), orgId))
                .thenReturn(OrganizationSwitchResponse.builder()
                        .organizationId(orgId)
                        .name("Tenant Two")
                        .slug("tenant-two")
                        .role(OrganizationRole.OWNER)
                        .build());

        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/switch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.role").value("OWNER"));
    }

    @Test
    void addMember_unauthenticated_returnsUnauthorized() throws Exception {
        UUID orgId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"other@infraxen.io\",\"role\":\"MEMBER\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(organizationService);
    }
}
