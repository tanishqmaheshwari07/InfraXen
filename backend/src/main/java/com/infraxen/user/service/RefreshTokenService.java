package com.infraxen.user.service;

import com.infraxen.user.entity.User;

import java.util.UUID;

public interface RefreshTokenService {

    record RefreshTokenRotationResult(User user, String refreshToken) {
    }

    String createRefreshToken(User user);

    RefreshTokenRotationResult rotateRefreshToken(String refreshToken);

    void revokeRefreshToken(String refreshToken);

    void revokeAllUserTokens(UUID userId);
}
