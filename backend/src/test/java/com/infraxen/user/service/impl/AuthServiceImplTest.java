package com.infraxen.user.service.impl;

import com.infraxen.user.dto.ChangePasswordRequest;
import com.infraxen.user.dto.ChangePasswordResponse;
import com.infraxen.user.dto.LoginRequest;
import com.infraxen.user.dto.LoginResponse;
import com.infraxen.user.dto.LogoutRequest;
import com.infraxen.user.dto.LogoutResponse;
import com.infraxen.user.dto.RefreshRequest;
import com.infraxen.user.dto.RefreshResponse;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import com.infraxen.user.service.JwtService;
import com.infraxen.user.service.RefreshTokenService;
import com.infraxen.user.service.RefreshTokenService.RefreshTokenRotationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @Mock
    private RefreshTokenService refreshTokenService;

    @InjectMocks
    private AuthServiceImpl authService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(authService, "accessTokenExpiration", 900000L);
    }

    @Test
    void refresh_rotatesRefreshTokenAndIssuesNewAccessToken() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("dev@infraxen.io");
        user.setEnabled(true);

        RefreshRequest request = new RefreshRequest();
        request.setRefreshToken("old-refresh-token");

        when(refreshTokenService.rotateRefreshToken("old-refresh-token"))
                .thenReturn(new RefreshTokenRotationResult(user, "new-refresh-token"));
        when(jwtService.generateAccessToken(user))
                .thenReturn("new-access-jwt");

        RefreshResponse response = authService.refresh(request);

        assertEquals("new-access-jwt", response.getAccessToken());
        assertEquals("new-refresh-token", response.getRefreshToken());
        assertEquals("Bearer", response.getTokenType());
        assertEquals(900000L, response.getExpiresIn());
    }

    @Test
    void logout_revokesTokenAndReturnsSafeSuccessMessage() {
        LogoutRequest request = new LogoutRequest();
        request.setRefreshToken("valid-refresh-token");

        LogoutResponse firstResponse = authService.logout(request);
        LogoutResponse repeatedResponse = authService.logout(request);

        assertEquals("Logged out successfully", firstResponse.getMessage());
        assertEquals("Logged out successfully", repeatedResponse.getMessage());
        verify(refreshTokenService, times(2)).revokeRefreshToken("valid-refresh-token");
    }

    @Test
    void logoutAll_revokesAllTokensForAuthenticatedUser() {
        UUID userId = UUID.randomUUID();

        LogoutResponse response = authService.logoutAll(userId);

        assertEquals("Logged out from all sessions successfully", response.getMessage());
        verify(refreshTokenService).revokeAllUserTokens(userId);
    }

    @Test
    void logoutAll_throwsUnauthorizedWhenUserIdNull() {
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> authService.logoutAll(null)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void changePassword_validCurrentPassword_updatesHashAndRevokesAllTokens() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("dev@infraxen.io");
        user.setPasswordHash("old-bcrypt-hash");
        user.setEnabled(true);

        ChangePasswordRequest request = new ChangePasswordRequest();
        request.setCurrentPassword("OldPassword123!");
        request.setNewPassword("NewStrongPassword456!");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("OldPassword123!", "old-bcrypt-hash")).thenReturn(true);
        when(passwordEncoder.matches("NewStrongPassword456!", "old-bcrypt-hash")).thenReturn(false);
        when(passwordEncoder.encode("NewStrongPassword456!")).thenReturn("new-bcrypt-hash");

        ChangePasswordResponse response = authService.changePassword(userId, request);

        assertEquals("Password changed successfully", response.getMessage());
        assertEquals("new-bcrypt-hash", user.getPasswordHash());
        assertNotNull(user.getPasswordChangedAt());
        verify(userRepository).save(user);
        verify(refreshTokenService).revokeAllUserTokens(userId);
    }

    @Test
    void changePassword_invalidCurrentPassword_throwsBadRequestWithoutRevokingTokens() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setPasswordHash("old-bcrypt-hash");
        user.setEnabled(true);

        ChangePasswordRequest request = new ChangePasswordRequest();
        request.setCurrentPassword("WrongPassword!");
        request.setNewPassword("NewStrongPassword456!");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPassword!", "old-bcrypt-hash")).thenReturn(false);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> authService.changePassword(userId, request)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void changePassword_disabledAccount_throwsUnauthorized() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setPasswordHash("old-bcrypt-hash");
        user.setEnabled(false);

        ChangePasswordRequest request = new ChangePasswordRequest();
        request.setCurrentPassword("OldPassword123!");
        request.setNewPassword("NewStrongPassword456!");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> authService.changePassword(userId, request)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void login_disabledAccount_throwsUnauthorized() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("disabled@infraxen.io");
        user.setEnabled(false);

        LoginRequest request = new LoginRequest();
        request.setEmail("Disabled@InfraXen.io");
        request.setPassword("Password123!");

        when(userRepository.findByEmailIgnoreCaseForUpdate("disabled@infraxen.io"))
                .thenReturn(Optional.of(user));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> authService.login(request)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertEquals("Invalid email or password", ex.getReason());
        verifyNoInteractions(jwtService, refreshTokenService);
    }

    @Test
    void login_repeatedFailuresTriggerTemporaryLockout_andAutoUnlockAfterExpiry() {
        ReflectionTestUtils.setField(authService, "maxFailedAttempts", 3);
        ReflectionTestUtils.setField(authService, "lockoutDurationSeconds", 900L);

        User user = new User();
        user.setId(UUID.randomUUID());
        user.setName("Dev");
        user.setEmail("dev@infraxen.io");
        user.setPasswordHash("hashed");
        user.setEnabled(true);

        LoginRequest badRequest = new LoginRequest();
        badRequest.setEmail("dev@infraxen.io");
        badRequest.setPassword("wrong");

        when(userRepository.findByEmailIgnoreCaseForUpdate("dev@infraxen.io")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "hashed")).thenReturn(false);

        for (int i = 0; i < 2; i++) {
            ResponseStatusException ex = assertThrows(
                    ResponseStatusException.class,
                    () -> authService.login(badRequest)
            );
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }

        ResponseStatusException lockedEx = assertThrows(
                ResponseStatusException.class,
                () -> authService.login(badRequest)
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, lockedEx.getStatusCode());
        assertNotNull(user.getLockedUntil());

        // Simulate lockout window expiry
        user.setLockedUntil(OffsetDateTime.now().minusSeconds(1));

        LoginRequest goodRequest = new LoginRequest();
        goodRequest.setEmail("dev@infraxen.io");
        goodRequest.setPassword("correct");

        when(passwordEncoder.matches("correct", "hashed")).thenReturn(true);
        when(jwtService.generateAccessToken(user)).thenReturn("access-jwt");
        when(refreshTokenService.createRefreshToken(user)).thenReturn("refresh-token");

        LoginResponse response = authService.login(goodRequest);

        assertEquals("access-jwt", response.getAccessToken());
        assertEquals(0, user.getFailedLoginAttempts());
        assertNull(user.getLockedUntil());
    }
}
