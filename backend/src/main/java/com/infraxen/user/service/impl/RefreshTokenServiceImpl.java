package com.infraxen.user.service.impl;

import com.infraxen.user.entity.RefreshToken;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.RefreshTokenRepository;
import com.infraxen.user.repository.UserRepository;
import com.infraxen.user.service.RefreshTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class RefreshTokenServiceImpl implements RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenServiceImpl.class);

    private static final long DEFAULT_REFRESH_TOKEN_VALIDITY_SECONDS = 7 * 24 * 60 * 60;
    private static final String REASON_ROTATED = "ROTATED";
    private static final String REASON_LOGOUT = "LOGOUT";
    private static final String REASON_LOGOUT_ALL = "LOGOUT_ALL";
    private static final String REASON_REUSE_DETECTED = "REUSE_DETECTED";
    private static final String INVALID_REFRESH_TOKEN_MESSAGE = "Invalid or expired refresh token";

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final long refreshTokenValiditySeconds;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public RefreshTokenServiceImpl(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            @Value("${jwt.refresh-token-expiration-seconds:604800}") long refreshTokenValiditySeconds) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
        if (refreshTokenValiditySeconds <= 0) {
            throw new IllegalStateException("jwt.refresh-token-expiration-seconds must be positive");
        }
        this.refreshTokenValiditySeconds = refreshTokenValiditySeconds;
    }

    public RefreshTokenServiceImpl(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository) {
        this(refreshTokenRepository, userRepository, DEFAULT_REFRESH_TOKEN_VALIDITY_SECONDS);
    }

    @Override
    @Transactional
    public String createRefreshToken(User user) {
        UUID familyId = UUID.randomUUID();
        return createTokenInFamily(user, familyId, Instant.now()).rawToken();
    }

    @Override
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public RefreshTokenRotationResult rotateRefreshToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw unauthorized();
        }

        RefreshToken existingToken = refreshTokenRepository
                .findByTokenHashForUpdate(hashToken(rawToken))
                .orElseThrow(this::unauthorized);

        Instant now = Instant.now();

        if (existingToken.getExpiresAt().isBefore(now)) {
            log.info("SECURITY_EVENT=EXPIRED_REFRESH_TOKEN userId={} familyId={} tokenId={}",
                    existingToken.getUserId(),
                    existingToken.getFamilyId(),
                    existingToken.getId());
            throw unauthorized();
        }

        if (existingToken.getRevokedAt() != null) {
            if (isRotatedToken(existingToken)) {
                int revokedCount = refreshTokenRepository.revokeActiveTokensByFamilyId(
                        existingToken.getFamilyId(),
                        now,
                        REASON_REUSE_DETECTED
                );
                log.warn("SECURITY_EVENT=REFRESH_TOKEN_REUSE_DETECTED userId={} familyId={} tokenId={} revokedActiveTokens={}",
                        existingToken.getUserId(),
                        existingToken.getFamilyId(),
                        existingToken.getId(),
                        revokedCount);
            } else {
                log.info("SECURITY_EVENT=REVOKED_REFRESH_TOKEN_REJECTED userId={} familyId={} tokenId={} reason={}",
                        existingToken.getUserId(),
                        existingToken.getFamilyId(),
                        existingToken.getId(),
                        existingToken.getRevocationReason());
            }
            throw unauthorized();
        }

        User user = userRepository.findById(existingToken.getUserId())
                .orElseThrow(this::unauthorized);

        if (!user.isEnabled()) {
            log.info("SECURITY_EVENT=DISABLED_USER_REFRESH_REJECTED userId={} familyId={}",
                    user.getId(),
                    existingToken.getFamilyId());
            throw unauthorized();
        }

        CreatedToken replacement = createTokenInFamily(user, existingToken.getFamilyId(), now);

        existingToken.setRevokedAt(now);
        existingToken.setRevocationReason(REASON_ROTATED);
        existingToken.setReplacedByTokenId(replacement.entity().getId());
        refreshTokenRepository.save(existingToken);

        return new RefreshTokenRotationResult(user, replacement.rawToken());
    }

    @Override
    @Transactional
    public void revokeRefreshToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }

        refreshTokenRepository
                .findByTokenHashForUpdate(hashToken(rawToken))
                .ifPresent(token -> {
                    if (token.getRevokedAt() == null) {
                        token.setRevokedAt(Instant.now());
                        token.setRevocationReason(REASON_LOGOUT);
                        refreshTokenRepository.save(token);
                        log.info("SECURITY_EVENT=REFRESH_TOKEN_REVOKED_LOGOUT userId={} familyId={} tokenId={}",
                                token.getUserId(),
                                token.getFamilyId(),
                                token.getId());
                    }
                });
    }

    @Override
    @Transactional
    public void revokeAllUserTokens(UUID userId) {
        if (userId == null) {
            return;
        }

        int revokedCount = refreshTokenRepository.revokeAllActiveTokensByUserId(
                userId,
                Instant.now(),
                REASON_LOGOUT_ALL
        );
        log.info("SECURITY_EVENT=USER_LOGOUT_ALL userId={} revokedActiveTokens={}",
                userId,
                revokedCount);
    }

    private CreatedToken createTokenInFamily(User user, UUID familyId, Instant now) {
        String rawToken = generateSecureToken();

        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUserId(user.getId());
        refreshToken.setFamilyId(familyId);
        refreshToken.setTokenHash(hashToken(rawToken));
        refreshToken.setExpiresAt(now.plusSeconds(refreshTokenValiditySeconds));
        refreshToken.setCreatedAt(now);

        RefreshToken saved = refreshTokenRepository.save(refreshToken);
        return new CreatedToken(saved, rawToken);
    }

    private boolean isRotatedToken(RefreshToken token) {
        return token.getReplacedByTokenId() != null
                || REASON_ROTATED.equals(token.getRevocationReason());
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                INVALID_REFRESH_TOKEN_MESSAGE
        );
    }

    private String generateSecureToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }

    private String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    rawToken.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hash);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Unable to hash refresh token", exception);
        }
    }

    private record CreatedToken(RefreshToken entity, String rawToken) {
    }
}
