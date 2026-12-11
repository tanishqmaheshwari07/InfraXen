package com.infraxen.config;

import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.Map;

@Configuration
@ConfigurationProperties(prefix = "jwt")
@Getter
@Setter
public class JwtProperties {

    private static final int MIN_SECRET_BYTES = 32;

    private String secret;
    private String keyId = "key-1";
    private Map<String, String> previousKeys = new HashMap<>();
    private long accessTokenExpiration = 900_000L;
    private long refreshTokenExpirationSeconds = 604_800L;
    private String issuer = "infraxen-api";
    private String audience = "infraxen-client";

    @PostConstruct
    public void validate() {
        validateSecret("jwt.secret", secret);

        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("jwt.key-id must not be blank");
        }

        if (previousKeys != null) {
            for (Map.Entry<String, String> entry : previousKeys.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank()) {
                    throw new IllegalStateException("jwt.previous-keys key ID must not be blank");
                }
                validateSecret("jwt.previous-keys." + entry.getKey(), entry.getValue());
            }
        }

        if (accessTokenExpiration <= 0) {
            throw new IllegalStateException("jwt.access-token-expiration must be positive");
        }

        if (refreshTokenExpirationSeconds <= 0) {
            throw new IllegalStateException("jwt.refresh-token-expiration-seconds must be positive");
        }

        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("jwt.issuer must not be blank");
        }

        if (audience == null || audience.isBlank()) {
            throw new IllegalStateException("jwt.audience must not be blank");
        }
    }

    public static byte[] decodeAndValidateSecret(String propertyName, String rawSecret) {
        if (rawSecret == null || rawSecret.isBlank()) {
            throw new IllegalStateException(
                    propertyName + " must be configured and non-blank");
        }

        String trimmed = rawSecret.trim();
        if (trimmed.toLowerCase().contains("replace-with") || trimmed.toLowerCase().contains("changeme")) {
            throw new IllegalStateException(
                    propertyName + " must not use a placeholder value");
        }

        byte[] keyBytes;
        try {
            keyBytes = (trimmed.indexOf('-') >= 0 || trimmed.indexOf('_') >= 0)
                    ? Decoders.BASE64URL.decode(trimmed)
                    : Decoders.BASE64.decode(trimmed);
        } catch (DecodingException | IllegalArgumentException exception) {
            throw new IllegalStateException(
                    propertyName + " must be a valid Base64-encoded secret", exception);
        }

        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    propertyName + " must be at least 256 bits (32 bytes)");
        }

        if (hasRepeatedSingleByte(keyBytes)) {
            throw new IllegalStateException(
                    propertyName + " has insufficient entropy");
        }

        return keyBytes;
    }

    private static void validateSecret(String propertyName, String rawSecret) {
        decodeAndValidateSecret(propertyName, rawSecret);
    }

    private static boolean hasRepeatedSingleByte(byte[] bytes) {
        byte first = bytes[0];
        for (int i = 1; i < bytes.length; i++) {
            if (bytes[i] != first) {
                return false;
            }
        }
        return true;
    }
}
