package com.infraxen.user.service;

import com.infraxen.config.JwtProperties;
import com.infraxen.user.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String SECRET_BASE64 = Base64.getEncoder().encodeToString(
            "infraxen-test-secret-key-at-least-32-bytes-long!".getBytes()
    );
    private static final String OTHER_SECRET_BASE64 = Base64.getEncoder().encodeToString(
            "another-different-secret-key-at-least-32-bytes!".getBytes()
    );
    private static final String ISSUER = "infraxen-api";
    private static final String AUDIENCE = "infraxen-client";

    private JwtService jwtService;
    private SecretKey signingKey;
    private User user;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(SECRET_BASE64, 900_000L, ISSUER, AUDIENCE);
        signingKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_BASE64));

        user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("engineer@infraxen.io");
        user.setEnabled(true);
    }

    @Test
    void generateAccessToken_andValidate_succeedsWithExpectedClaims() {
        String token = jwtService.generateAccessToken(user);

        Claims claims = jwtService.validateAndExtractClaims(token);

        assertTrue(jwtService.isTokenValid(token));
        assertEquals(user.getId(), jwtService.extractUserId(token));
        assertEquals(user.getEmail(), jwtService.extractEmail(token));
        assertEquals(ISSUER, claims.getIssuer());
        assertTrue(claims.getAudience().contains(AUDIENCE));
        assertEquals(JwtService.TOKEN_TYPE_ACCESS, claims.get(JwtService.CLAIM_TOKEN_TYPE, String.class));
        assertNotNull(claims.getIssuedAt());
        assertNotNull(claims.getExpiration());
    }

    @Test
    void validateAndExtractClaims_rejectsMalformedJwt() {
        assertFalse(jwtService.isTokenValid("not.a.valid-jwt"));
        assertThrows(JwtException.class, () -> jwtService.validateAndExtractClaims("not.a.valid-jwt"));
    }

    @Test
    void validateAndExtractClaims_rejectsExpiredJwt() {
        Date pastIssuedAt = new Date(System.currentTimeMillis() - 120_000);
        Date pastExp = new Date(System.currentTimeMillis() - 60_000);

        String expiredToken = Jwts.builder()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_EMAIL, user.getEmail())
                .claim(JwtService.CLAIM_TOKEN_TYPE, JwtService.TOKEN_TYPE_ACCESS)
                .issuedAt(pastIssuedAt)
                .expiration(pastExp)
                .signWith(signingKey)
                .compact();

        assertFalse(jwtService.isTokenValid(expiredToken));
        assertThrows(ExpiredJwtException.class, () -> jwtService.validateAndExtractClaims(expiredToken));
    }

    @Test
    void validateAndExtractClaims_rejectsInvalidSignature() {
        SecretKey otherKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(OTHER_SECRET_BASE64));

        String wrongSigToken = Jwts.builder()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_EMAIL, user.getEmail())
                .claim(JwtService.CLAIM_TOKEN_TYPE, JwtService.TOKEN_TYPE_ACCESS)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(otherKey)
                .compact();

        assertFalse(jwtService.isTokenValid(wrongSigToken));
        assertThrows(SignatureException.class, () -> jwtService.validateAndExtractClaims(wrongSigToken));
    }

    @Test
    void validateAndExtractClaims_rejectsWrongIssuer() {
        String wrongIssuerToken = Jwts.builder()
                .issuer("rogue-issuer")
                .audience().add(AUDIENCE).and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_EMAIL, user.getEmail())
                .claim(JwtService.CLAIM_TOKEN_TYPE, JwtService.TOKEN_TYPE_ACCESS)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(signingKey)
                .compact();

        assertFalse(jwtService.isTokenValid(wrongIssuerToken));
        assertThrows(JwtException.class, () -> jwtService.validateAndExtractClaims(wrongIssuerToken));
    }

    @Test
    void validateAndExtractClaims_rejectsWrongAudience() {
        String wrongAudienceToken = Jwts.builder()
                .issuer(ISSUER)
                .audience().add("other-audience").and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_EMAIL, user.getEmail())
                .claim(JwtService.CLAIM_TOKEN_TYPE, JwtService.TOKEN_TYPE_ACCESS)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(signingKey)
                .compact();

        assertFalse(jwtService.isTokenValid(wrongAudienceToken));
        assertThrows(JwtException.class, () -> jwtService.validateAndExtractClaims(wrongAudienceToken));
    }

    @Test
    void validateAndExtractClaims_rejectsIncorrectTokenType() {
        String refreshLikeToken = Jwts.builder()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_EMAIL, user.getEmail())
                .claim(JwtService.CLAIM_TOKEN_TYPE, "refresh")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(signingKey)
                .compact();

        assertFalse(jwtService.isTokenValid(refreshLikeToken));
        assertThrows(JwtException.class, () -> jwtService.validateAndExtractClaims(refreshLikeToken));
    }

    @Test
    void validateAndExtractClaims_rejectsMissingRequiredClaims() {
        String missingEmailToken = Jwts.builder()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_TOKEN_TYPE, JwtService.TOKEN_TYPE_ACCESS)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(signingKey)
                .compact();

        assertFalse(jwtService.isTokenValid(missingEmailToken));
        assertThrows(JwtException.class, () -> jwtService.validateAndExtractClaims(missingEmailToken));
    }

    @Test
    void generateAccessToken_includesKidHeaderAndSupportsKeyRotation() {
        JwtProperties oldProps = new JwtProperties();
        oldProps.setSecret(OTHER_SECRET_BASE64);
        oldProps.setKeyId("key-1");
        oldProps.setAccessTokenExpiration(900_000L);
        oldProps.setIssuer(ISSUER);
        oldProps.setAudience(AUDIENCE);
        JwtService oldJwtService = new JwtService(oldProps);

        String tokenSignedWithOldKey = oldJwtService.generateAccessToken(user);

        Jws<Claims> parsed = Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(OTHER_SECRET_BASE64)))
                .build()
                .parseSignedClaims(tokenSignedWithOldKey);
        assertEquals("key-1", parsed.getHeader().getKeyId());

        JwtProperties rotatedProps = new JwtProperties();
        rotatedProps.setSecret(SECRET_BASE64);
        rotatedProps.setKeyId("key-2");
        rotatedProps.setPreviousKeys(Map.of("key-1", OTHER_SECRET_BASE64));
        rotatedProps.setAccessTokenExpiration(900_000L);
        rotatedProps.setIssuer(ISSUER);
        rotatedProps.setAudience(AUDIENCE);
        JwtService rotatedJwtService = new JwtService(rotatedProps);

        assertTrue(rotatedJwtService.isTokenValid(tokenSignedWithOldKey));
        assertEquals(user.getId(), rotatedJwtService.extractUserId(tokenSignedWithOldKey));
    }

    @Test
    void validateAndExtractClaims_rejectsUnknownKidHeader() {
        String unknownKidToken = Jwts.builder()
                .header().keyId("unknown-kid").and()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(user.getId().toString())
                .claim(JwtService.CLAIM_EMAIL, user.getEmail())
                .claim(JwtService.CLAIM_TOKEN_TYPE, JwtService.TOKEN_TYPE_ACCESS)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(signingKey)
                .compact();

        assertFalse(jwtService.isTokenValid(unknownKidToken));
        assertThrows(JwtException.class, () -> jwtService.validateAndExtractClaims(unknownKidToken));
    }
}
