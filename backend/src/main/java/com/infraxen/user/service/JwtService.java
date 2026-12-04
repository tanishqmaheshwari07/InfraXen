package com.infraxen.user.service;

import com.infraxen.config.JwtProperties;
import com.infraxen.user.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.security.Key;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class JwtService {

    public static final String CLAIM_EMAIL = "email";
    public static final String CLAIM_TOKEN_TYPE = "token_type";
    public static final String TOKEN_TYPE_ACCESS = "access";

    private final SecretKey activeSigningKey;
    private final String activeKeyId;
    private final Map<String, SecretKey> verificationKeys;
    private final long accessTokenExpiration;
    private final String issuer;
    private final String audience;

    @Autowired
    public JwtService(JwtProperties properties) {
        properties.validate();

        byte[] activeKeyBytes = JwtProperties.decodeAndValidateSecret(
                "jwt.secret",
                properties.getSecret()
        );
        this.activeSigningKey = Keys.hmacShaKeyFor(activeKeyBytes);
        this.activeKeyId = properties.getKeyId();
        this.accessTokenExpiration = properties.getAccessTokenExpiration();
        this.issuer = properties.getIssuer();
        this.audience = properties.getAudience();

        Map<String, SecretKey> keys = new HashMap<>();
        keys.put(this.activeKeyId, this.activeSigningKey);
        if (properties.getPreviousKeys() != null) {
            for (Map.Entry<String, String> entry : properties.getPreviousKeys().entrySet()) {
                byte[] prevBytes = JwtProperties.decodeAndValidateSecret(
                        "jwt.previous-keys." + entry.getKey(),
                        entry.getValue()
                );
                keys.put(entry.getKey(), Keys.hmacShaKeyFor(prevBytes));
            }
        }
        this.verificationKeys = Collections.unmodifiableMap(keys);
    }

    public JwtService(
            String secret,
            long accessTokenExpiration,
            String issuer,
            String audience) {
        this(buildProperties(secret, accessTokenExpiration, issuer, audience));
    }

    private static JwtProperties buildProperties(
            String secret,
            long accessTokenExpiration,
            String issuer,
            String audience) {
        JwtProperties props = new JwtProperties();
        props.setSecret(secret);
        props.setAccessTokenExpiration(accessTokenExpiration);
        props.setIssuer(issuer);
        props.setAudience(audience);
        return props;
    }

    public String generateAccessToken(User user) {

        Date issuedAt = new Date();
        Date expiration = new Date(
                issuedAt.getTime() + accessTokenExpiration
        );

        return Jwts.builder()
                .header()
                .keyId(activeKeyId)
                .and()
                .issuer(issuer)
                .audience().add(audience).and()
                .id(UUID.randomUUID().toString())
                .subject(user.getId().toString())
                .claim(CLAIM_EMAIL, user.getEmail())
                .claim(CLAIM_TOKEN_TYPE, TOKEN_TYPE_ACCESS)
                .issuedAt(issuedAt)
                .expiration(expiration)
                .signWith(activeSigningKey)
                .compact();
    }

    public Claims validateAndExtractClaims(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("JWT token must not be blank");
        }

        Claims claims = Jwts.parser()
                .keyLocator(new SigningKeyLocator())
                .requireIssuer(issuer)
                .requireAudience(audience)
                .require(CLAIM_TOKEN_TYPE, TOKEN_TYPE_ACCESS)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new JwtException("Missing subject claim");
        }
        UUID.fromString(subject);

        String email = claims.get(CLAIM_EMAIL, String.class);
        if (email == null || email.isBlank()) {
            throw new JwtException("Missing email claim");
        }

        if (claims.getIssuedAt() == null || claims.getExpiration() == null) {
            throw new JwtException("Missing required timestamp claims");
        }

        return claims;
    }

    public UUID extractUserId(String token) {
        Claims claims = validateAndExtractClaims(token);
        return UUID.fromString(claims.getSubject());
    }

    public String extractEmail(String token) {
        Claims claims = validateAndExtractClaims(token);
        return claims.get(CLAIM_EMAIL, String.class);
    }

    public boolean isTokenValid(String token) {
        try {
            validateAndExtractClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException exception) {
            return false;
        }
    }

    private final class SigningKeyLocator extends LocatorAdapter<Key> {

        @Override
        public Key locate(JwsHeader header) {
            String kid = header.getKeyId();
            if (kid == null || kid.isBlank()) {
                return activeSigningKey;
            }
            SecretKey key = verificationKeys.get(kid);
            if (key == null) {
                throw new JwtException("Unknown signing key id");
            }
            return key;
        }
    }
}
