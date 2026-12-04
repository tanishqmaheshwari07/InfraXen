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
import com.infraxen.user.service.AuthService;
import com.infraxen.user.service.JwtService;
import com.infraxen.user.service.RefreshTokenService;

import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceImpl.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;

    @Value("${jwt.access-token-expiration}")
    private long accessTokenExpiration;

    @Value("${auth.login.max-failed-attempts:5}")
    private int maxFailedAttempts = 5;

    @Value("${auth.login.lockout-duration-seconds:900}")
    private long lockoutDurationSeconds = 900L;

    @Override
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public LoginResponse login(LoginRequest request) {

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);

        User user = userRepository.findByEmailIgnoreCaseForUpdate(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Invalid email or password"
                ));

        if (!user.isEnabled()) {
            log.warn("SECURITY_EVENT=DISABLED_USER_LOGIN_ATTEMPT userId={}", user.getId());
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid email or password"
            );
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (user.getLockedUntil() != null) {
            if (user.getLockedUntil().isAfter(now)) {
                log.warn("SECURITY_EVENT=LOGIN_BLOCKED_TEMP_LOCKOUT userId={}", user.getId());
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many failed login attempts. Please try again later."
                );
            }
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
        }

        boolean passwordMatches = passwordEncoder.matches(
                request.getPassword(),
                user.getPasswordHash()
        );

        if (!passwordMatches) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);

            if (attempts >= maxFailedAttempts) {
                user.setLockedUntil(now.plusSeconds(lockoutDurationSeconds));
                userRepository.save(user);
                log.warn("SECURITY_EVENT=ACCOUNT_TEMPORARILY_LOCKED userId={} lockoutSeconds={}",
                        user.getId(), lockoutDurationSeconds);
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many failed login attempts. Please try again later."
                );
            }

            userRepository.save(user);
            log.info("SECURITY_EVENT=LOGIN_FAILED userId={} attempts={}", user.getId(), attempts);
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid email or password"
            );
        }

        if (user.getFailedLoginAttempts() > 0 || user.getLockedUntil() != null) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
            userRepository.save(user);
        }

        String accessToken = jwtService.generateAccessToken(user);
        String refreshToken = refreshTokenService.createRefreshToken(user);

        return LoginResponse.builder()
                .id(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .tokenType("Bearer")
                .expiresIn(accessTokenExpiration)
                .build();
    }

    @Override
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public RefreshResponse refresh(RefreshRequest request) {

        RefreshTokenService.RefreshTokenRotationResult rotationResult =
                refreshTokenService.rotateRefreshToken(request.getRefreshToken());

        String newAccessToken = jwtService.generateAccessToken(rotationResult.user());

        return RefreshResponse.builder()
                .accessToken(newAccessToken)
                .refreshToken(rotationResult.refreshToken())
                .tokenType("Bearer")
                .expiresIn(accessTokenExpiration)
                .build();
    }

    @Override
    @Transactional
    public LogoutResponse logout(LogoutRequest request) {
        refreshTokenService.revokeRefreshToken(request.getRefreshToken());

        return LogoutResponse.builder()
                .message("Logged out successfully")
                .build();
    }

    @Override
    @Transactional
    public LogoutResponse logoutAll(UUID userId) {
        if (userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        refreshTokenService.revokeAllUserTokens(userId);

        return LogoutResponse.builder()
                .message("Logged out from all sessions successfully")
                .build();
    }

    @Override
    @Transactional
    public ChangePasswordResponse changePassword(UUID userId, ChangePasswordRequest request) {
        if (userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authentication required"
                ));

        if (!user.isEnabled()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Account is disabled"
            );
        }

        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Current password is incorrect"
            );
        }

        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "New password must be different from current password"
            );
        }

        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        user.setPasswordChangedAt(OffsetDateTime.now());
        userRepository.save(user);

        refreshTokenService.revokeAllUserTokens(user.getId());
        log.info("SECURITY_EVENT=PASSWORD_CHANGED userId={}", user.getId());

        return ChangePasswordResponse.builder()
                .message("Password changed successfully")
                .build();
    }
}
