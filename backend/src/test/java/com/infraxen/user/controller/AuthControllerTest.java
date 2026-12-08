package com.infraxen.user.controller;

import com.infraxen.common.exception.DuplicateResourceException;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.user.dto.ChangePasswordRequest;
import com.infraxen.user.dto.ChangePasswordResponse;
import com.infraxen.user.dto.LogoutRequest;
import com.infraxen.user.dto.LogoutResponse;
import com.infraxen.user.dto.RegisterRequest;
import com.infraxen.user.dto.RegisterResponse;
import com.infraxen.user.entity.User;
import com.infraxen.user.service.AuthService;
import com.infraxen.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    private MockMvc mockMvc;

    @Mock
    private UserService userService;

    @Mock
    private AuthService authService;

    @InjectMocks
    private AuthController authController;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        mockMvc = MockMvcBuilders.standaloneSetup(authController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void logout_returnsOkEvenForRepeatedOrInvalidToken() throws Exception {
        when(authService.logout(any(LogoutRequest.class)))
                .thenReturn(LogoutResponse.builder().message("Logged out successfully").build());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"any-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Logged out successfully"));

        verify(authService).logout(any(LogoutRequest.class));
    }

    @Test
    void logoutAll_usesAuthenticatedUserIdFromSecurityContext() throws Exception {
        UUID authenticatedUserId = UUID.randomUUID();
        User principal = new User();
        principal.setId(authenticatedUserId);
        principal.setEmail("user@infraxen.io");
        principal.setEnabled(true);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList())
        );

        when(authService.logoutAll(authenticatedUserId))
                .thenReturn(LogoutResponse.builder()
                        .message("Logged out from all sessions successfully")
                        .build());

        mockMvc.perform(post("/api/v1/auth/logout-all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Logged out from all sessions successfully"));

        verify(authService).logoutAll(authenticatedUserId);
    }

    @Test
    void logoutAll_returnsUnauthorizedWhenNotAuthenticated() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout-all"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(authService);
    }

    @Test
    void changePassword_authenticatedUser_returnsOk() throws Exception {
        UUID authenticatedUserId = UUID.randomUUID();
        User principal = new User();
        principal.setId(authenticatedUserId);
        principal.setEmail("user@infraxen.io");
        principal.setEnabled(true);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList())
        );

        when(authService.changePassword(
                org.mockito.ArgumentMatchers.eq(authenticatedUserId),
                any(ChangePasswordRequest.class)))
                .thenReturn(ChangePasswordResponse.builder()
                        .message("Password changed successfully")
                        .build());

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"OldPass123!\",\"newPassword\":\"NewPass456!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Password changed successfully"));
    }

    @Test
    void changePassword_unauthenticatedUser_returnsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"OldPass123!\",\"newPassword\":\"NewPass456!\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(authService);
    }

    @Test
    void register_validInput_returnsCreatedWithRegisterResponse() throws Exception {
        UUID userId = UUID.randomUUID();
        OffsetDateTime createdAt = OffsetDateTime.now();

        when(userService.registerUser(any(RegisterRequest.class)))
                .thenReturn(RegisterResponse.builder()
                        .id(userId)
                        .name("Tanishq")
                        .email("tanishq@gmail.com")
                        .createdAt(createdAt)
                        .build());

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tanishq\",\"email\":\"tanishq@gmail.com\",\"password\":\"StrongPass#2026\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andExpect(jsonPath("$.name").value("Tanishq"))
                .andExpect(jsonPath("$.email").value("tanishq@gmail.com"))
                .andExpect(jsonPath("$.createdAt").exists());
    }

    @Test
    void register_invalidName_returnsBadRequestWithFieldError() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"T\",\"email\":\"tanishq@gmail.com\",\"password\":\"StrongPass#2026\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.validationErrors.name").exists());

        verifyNoInteractions(userService);
    }

    @Test
    void register_invalidEmail_returnsBadRequestWithFieldError() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tanishq\",\"email\":\"not-an-email\",\"password\":\"StrongPass#2026\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.validationErrors.email").exists());

        verifyNoInteractions(userService);
    }

    @Test
    void register_invalidPassword_returnsBadRequestWithFieldError() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tanishq\",\"email\":\"tanishq@gmail.com\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.validationErrors.password")
                        .value("Password must be between 8 and 72 characters"));

        verifyNoInteractions(userService);
    }

    @Test
    void register_duplicateEmail_returnsConflict() throws Exception {
        when(userService.registerUser(any(RegisterRequest.class)))
                .thenThrow(new DuplicateResourceException("Email is already registered"));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tanishq\",\"email\":\"tanishq@gmail.com\",\"password\":\"StrongPass#2026\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Email is already registered"));
    }

    @Test
    void register_malformedJson_returnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tanishq\","))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Malformed or unreadable JSON request body"));

        verifyNoInteractions(userService);
    }

    @Test
    void register_databaseConstraintError_returnsConflict() throws Exception {
        when(userService.registerUser(any(RegisterRequest.class)))
                .thenThrow(new DataIntegrityViolationException("constraint failure"));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tanishq\",\"email\":\"tanishq@gmail.com\",\"password\":\"StrongPass#2026\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Database constraint violation"));
    }
}
