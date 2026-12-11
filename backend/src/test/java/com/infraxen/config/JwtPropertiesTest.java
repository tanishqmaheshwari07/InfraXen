package com.infraxen.config;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JwtPropertiesTest {

    private static final String VALID_SECRET = Base64.getEncoder().encodeToString(
            "infraxen-strong-secret-key-at-least-32-bytes!".getBytes()
    );

    @Test
    void validate_succeedsForValidConfiguration() {
        JwtProperties properties = validProperties();
        assertDoesNotThrow(properties::validate);
    }

    @Test
    void validate_succeedsForValidBase64UrlSecretWithUnderscoreAndDash() {
        byte[] raw = new byte[32];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) (i == 0 ? 0xfb : (i == 1 ? 0xff : i + 10));
        }
        String base64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        assertTrue(base64Url.contains("_") || base64Url.contains("-"));

        JwtProperties properties = validProperties();
        properties.setSecret(base64Url);
        assertDoesNotThrow(properties::validate);
    }

    @Test
    void validate_failsWhenSecretMissingOrBlank() {
        JwtProperties nullSecret = validProperties();
        nullSecret.setSecret(null);
        assertThrows(IllegalStateException.class, nullSecret::validate);

        JwtProperties blankSecret = validProperties();
        blankSecret.setSecret("   ");
        assertThrows(IllegalStateException.class, blankSecret::validate);
    }

    @Test
    void validate_failsForPlaceholderSecret() {
        JwtProperties properties = validProperties();
        properties.setSecret("replace-with-base64-encoded-256-bit-secret");
        assertThrows(IllegalStateException.class, properties::validate);
    }

    @Test
    void validate_failsForInvalidBase64Secret() {
        JwtProperties properties = validProperties();
        properties.setSecret("not!valid!base64!!!");
        assertThrows(IllegalStateException.class, properties::validate);
    }

    @Test
    void validate_failsWhenSecretShorterThan256Bits() {
        JwtProperties properties = validProperties();
        properties.setSecret(Base64.getEncoder().encodeToString("too-short-secret".getBytes()));
        assertThrows(IllegalStateException.class, properties::validate);
    }

    @Test
    void validate_failsWhenSecretHasRepeatedSingleByte() {
        JwtProperties properties = validProperties();
        byte[] weakBytes = new byte[32];
        properties.setSecret(Base64.getEncoder().encodeToString(weakBytes));
        assertThrows(IllegalStateException.class, properties::validate);
    }

    @Test
    void validate_failsForInvalidExpirationsOrMetadata() {
        JwtProperties badAccessExp = validProperties();
        badAccessExp.setAccessTokenExpiration(0);
        assertThrows(IllegalStateException.class, badAccessExp::validate);

        JwtProperties badRefreshExp = validProperties();
        badRefreshExp.setRefreshTokenExpirationSeconds(-10);
        assertThrows(IllegalStateException.class, badRefreshExp::validate);

        JwtProperties blankKeyId = validProperties();
        blankKeyId.setKeyId(" ");
        assertThrows(IllegalStateException.class, blankKeyId::validate);

        JwtProperties blankIssuer = validProperties();
        blankIssuer.setIssuer("");
        assertThrows(IllegalStateException.class, blankIssuer::validate);

        JwtProperties blankAudience = validProperties();
        blankAudience.setAudience("");
        assertThrows(IllegalStateException.class, blankAudience::validate);
    }

    @Test
    void validate_failsForWeakPreviousKey() {
        JwtProperties properties = validProperties();
        properties.setPreviousKeys(Map.of("old-key", Base64.getEncoder().encodeToString("short".getBytes())));
        assertThrows(IllegalStateException.class, properties::validate);
    }

    private JwtProperties validProperties() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(VALID_SECRET);
        properties.setKeyId("key-1");
        properties.setAccessTokenExpiration(900_000L);
        properties.setRefreshTokenExpirationSeconds(604_800L);
        properties.setIssuer("infraxen-api");
        properties.setAudience("infraxen-client");
        return properties;
    }
}
