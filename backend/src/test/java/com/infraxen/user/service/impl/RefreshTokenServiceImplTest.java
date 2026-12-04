package com.infraxen.user.service.impl;

import com.infraxen.user.entity.RefreshToken;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.RefreshTokenRepository;
import com.infraxen.user.repository.UserRepository;
import com.infraxen.user.service.RefreshTokenService.RefreshTokenRotationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceImplTest {

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private UserRepository userRepository;

    private RefreshTokenServiceImpl refreshTokenService;

    private User activeUser;

    @BeforeEach
    void setUp() {
        refreshTokenService = new RefreshTokenServiceImpl(refreshTokenRepository, userRepository);
        activeUser = new User();
        activeUser.setId(UUID.randomUUID());
        activeUser.setName("Test User");
        activeUser.setEmail("test@infraxen.io");
        activeUser.setEnabled(true);
    }

    @Test
    void createRefreshToken_assignsFamilyIdAndStoresSha256Hash() {
        when(refreshTokenRepository.save(any(RefreshToken.class)))
                .thenAnswer(invocation -> {
                    RefreshToken token = invocation.getArgument(0);
                    token.setId(UUID.randomUUID());
                    return token;
                });

        String rawToken = refreshTokenService.createRefreshToken(activeUser);

        assertNotNull(rawToken);
        assertFalse(rawToken.isBlank());

        var captor = org.mockito.ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());

        RefreshToken saved = captor.getValue();
        assertEquals(activeUser.getId(), saved.getUserId());
        assertNotNull(saved.getFamilyId());
        assertNotEquals(rawToken, saved.getTokenHash());
        assertEquals(sha256Hex(rawToken), saved.getTokenHash());
        assertTrue(saved.getExpiresAt().isAfter(Instant.now()));
        assertNull(saved.getRevokedAt());
    }

    @Test
    void rotateRefreshToken_preservesFamilyIdAndLinksReplacementToken() {
        String oldRawToken = "valid-raw-token";
        UUID familyId = UUID.randomUUID();

        RefreshToken existingToken = new RefreshToken();
        existingToken.setId(UUID.randomUUID());
        existingToken.setUserId(activeUser.getId());
        existingToken.setFamilyId(familyId);
        existingToken.setTokenHash(sha256Hex(oldRawToken));
        existingToken.setExpiresAt(Instant.now().plusSeconds(3600));
        existingToken.setCreatedAt(Instant.now().minusSeconds(60));

        when(refreshTokenRepository.findByTokenHashForUpdate(sha256Hex(oldRawToken)))
                .thenReturn(Optional.of(existingToken));
        when(userRepository.findById(activeUser.getId()))
                .thenReturn(Optional.of(activeUser));
        when(refreshTokenRepository.save(any(RefreshToken.class)))
                .thenAnswer(invocation -> {
                    RefreshToken token = invocation.getArgument(0);
                    if (token.getId() == null) {
                        token.setId(UUID.randomUUID());
                    }
                    return token;
                });

        RefreshTokenRotationResult result = refreshTokenService.rotateRefreshToken(oldRawToken);

        assertEquals(activeUser, result.user());
        assertNotNull(result.refreshToken());
        assertNotEquals(oldRawToken, result.refreshToken());
        assertNotNull(existingToken.getRevokedAt());
        assertEquals("ROTATED", existingToken.getRevocationReason());
        assertNotNull(existingToken.getReplacedByTokenId());

        var captor = org.mockito.ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository, times(2)).save(captor.capture());
        RefreshToken newToken = captor.getAllValues().get(0);
        assertEquals(familyId, newToken.getFamilyId());
        assertEquals(newToken.getId(), existingToken.getReplacedByTokenId());
    }

    @Test
    void rotateRefreshToken_reusedRotatedTokenRevokesEntireFamily() {
        String replayedRawToken = "already-rotated-token";
        UUID familyId = UUID.randomUUID();

        RefreshToken rotatedToken = new RefreshToken();
        rotatedToken.setId(UUID.randomUUID());
        rotatedToken.setUserId(activeUser.getId());
        rotatedToken.setFamilyId(familyId);
        rotatedToken.setTokenHash(sha256Hex(replayedRawToken));
        rotatedToken.setExpiresAt(Instant.now().plusSeconds(3600));
        rotatedToken.setRevokedAt(Instant.now().minusSeconds(30));
        rotatedToken.setRevocationReason("ROTATED");
        rotatedToken.setReplacedByTokenId(UUID.randomUUID());

        when(refreshTokenRepository.findByTokenHashForUpdate(sha256Hex(replayedRawToken)))
                .thenReturn(Optional.of(rotatedToken));
        when(refreshTokenRepository.revokeActiveTokensByFamilyId(
                eq(familyId), any(Instant.class), eq("REUSE_DETECTED")))
                .thenReturn(1);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> refreshTokenService.rotateRefreshToken(replayedRawToken)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertEquals("Invalid or expired refresh token", ex.getReason());
        verify(refreshTokenRepository).revokeActiveTokensByFamilyId(
                eq(familyId), any(Instant.class), eq("REUSE_DETECTED"));
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void rotateRefreshToken_loggedOutTokenDoesNotTriggerFalseReuseDetection() {
        String loggedOutRawToken = "logged-out-token";
        UUID familyId = UUID.randomUUID();

        RefreshToken loggedOutToken = new RefreshToken();
        loggedOutToken.setId(UUID.randomUUID());
        loggedOutToken.setUserId(activeUser.getId());
        loggedOutToken.setFamilyId(familyId);
        loggedOutToken.setTokenHash(sha256Hex(loggedOutRawToken));
        loggedOutToken.setExpiresAt(Instant.now().plusSeconds(3600));
        loggedOutToken.setRevokedAt(Instant.now().minusSeconds(15));
        loggedOutToken.setRevocationReason("LOGOUT");
        loggedOutToken.setReplacedByTokenId(null);

        when(refreshTokenRepository.findByTokenHashForUpdate(sha256Hex(loggedOutRawToken)))
                .thenReturn(Optional.of(loggedOutToken));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> refreshTokenService.rotateRefreshToken(loggedOutRawToken)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertEquals("Invalid or expired refresh token", ex.getReason());
        verify(refreshTokenRepository, never()).revokeActiveTokensByFamilyId(any(), any(), any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void rotateRefreshToken_expiredTokenIsHandledSeparatelyWithoutFamilyRevocation() {
        String expiredRawToken = "expired-token";
        UUID familyId = UUID.randomUUID();

        RefreshToken expiredToken = new RefreshToken();
        expiredToken.setId(UUID.randomUUID());
        expiredToken.setUserId(activeUser.getId());
        expiredToken.setFamilyId(familyId);
        expiredToken.setTokenHash(sha256Hex(expiredRawToken));
        expiredToken.setExpiresAt(Instant.now().minusSeconds(10));

        when(refreshTokenRepository.findByTokenHashForUpdate(sha256Hex(expiredRawToken)))
                .thenReturn(Optional.of(expiredToken));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> refreshTokenService.rotateRefreshToken(expiredRawToken)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertEquals("Invalid or expired refresh token", ex.getReason());
        verify(refreshTokenRepository, never()).revokeActiveTokensByFamilyId(any(), any(), any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void revokeRefreshToken_setsLogoutReasonAndIsIdempotent() {
        String rawToken = "active-token";
        RefreshToken token = new RefreshToken();
        token.setId(UUID.randomUUID());
        token.setUserId(activeUser.getId());
        token.setFamilyId(UUID.randomUUID());
        token.setTokenHash(sha256Hex(rawToken));
        token.setExpiresAt(Instant.now().plusSeconds(3600));

        when(refreshTokenRepository.findByTokenHashForUpdate(sha256Hex(rawToken)))
                .thenReturn(Optional.of(token));
        when(refreshTokenRepository.save(any(RefreshToken.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        refreshTokenService.revokeRefreshToken(rawToken);
        refreshTokenService.revokeRefreshToken(rawToken);

        assertNotNull(token.getRevokedAt());
        assertEquals("LOGOUT", token.getRevocationReason());
        assertNull(token.getReplacedByTokenId());
        verify(refreshTokenRepository, times(1)).save(token);
    }

    @Test
    void revokeRefreshToken_unknownTokenIsIdempotentAndDoesNotLeakExistence() {
        when(refreshTokenRepository.findByTokenHashForUpdate(any()))
                .thenReturn(Optional.empty());

        assertDoesNotThrow(() -> refreshTokenService.revokeRefreshToken("non-existent-token"));
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void revokeAllUserTokens_revokesAllActiveTokensForUser() {
        when(refreshTokenRepository.revokeAllActiveTokensByUserId(
                eq(activeUser.getId()), any(Instant.class), eq("LOGOUT_ALL")))
                .thenReturn(3);

        refreshTokenService.revokeAllUserTokens(activeUser.getId());

        verify(refreshTokenRepository).revokeAllActiveTokensByUserId(
                eq(activeUser.getId()), any(Instant.class), eq("LOGOUT_ALL"));
    }

    @Test
    void refreshAfterLogout_rejectsLoggedOutTokenAndKeepsItRevoked() {
        String rawToken = "session-token";
        RefreshToken token = new RefreshToken();
        token.setId(UUID.randomUUID());
        token.setUserId(activeUser.getId());
        token.setFamilyId(UUID.randomUUID());
        token.setTokenHash(sha256Hex(rawToken));
        token.setExpiresAt(Instant.now().plusSeconds(3600));

        when(refreshTokenRepository.findByTokenHashForUpdate(sha256Hex(rawToken)))
                .thenReturn(Optional.of(token));
        when(refreshTokenRepository.save(any(RefreshToken.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        refreshTokenService.revokeRefreshToken(rawToken);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> refreshTokenService.rotateRefreshToken(rawToken)
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        assertEquals("Invalid or expired refresh token", ex.getReason());
        verify(refreshTokenRepository, never()).revokeActiveTokensByFamilyId(any(), any(), any());
    }

    @Test
    void concurrentRefresh_onlyOneSucceedsAndReplayRevokesFamily() throws Exception {
        Map<String, RefreshToken> storeByHash = new ConcurrentHashMap<>();
        ReentrantLock rowLock = new ReentrantLock();

        RefreshTokenRepository lockingRepo = (RefreshTokenRepository) Proxy.newProxyInstance(
                RefreshTokenRepository.class.getClassLoader(),
                new Class[]{RefreshTokenRepository.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "save" -> {
                            RefreshToken token = (RefreshToken) args[0];
                            if (token.getId() == null) {
                                token.setId(UUID.randomUUID());
                            }
                            storeByHash.put(token.getTokenHash(), token);
                            return token;
                        }
                        case "findByTokenHashForUpdate" -> {
                            rowLock.lock();
                            try {
                                String hash = (String) args[0];
                                return Optional.ofNullable(storeByHash.get(hash));
                            } finally {
                                // Simulate sequential DB transaction serialization on the locked row
                            }
                        }
                        case "revokeActiveTokensByFamilyId" -> {
                            UUID familyId = (UUID) args[0];
                            Instant revokedAt = (Instant) args[1];
                            String reason = (String) args[2];
                            int count = 0;
                            for (RefreshToken t : storeByHash.values()) {
                                if (familyId.equals(t.getFamilyId()) && t.getRevokedAt() == null) {
                                    t.setRevokedAt(revokedAt);
                                    t.setRevocationReason(reason);
                                    count++;
                                }
                            }
                            return count;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    }
                }
        );

        when(userRepository.findById(activeUser.getId())).thenReturn(Optional.of(activeUser));

        RefreshTokenServiceImpl concurrentService =
                new RefreshTokenServiceImpl(lockingRepo, userRepository);

        String initialToken = concurrentService.createRefreshToken(activeUser);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger unauthorizedCount = new AtomicInteger(0);

        Callable<Void> task = () -> {
            startLatch.await();
            try {
                concurrentService.rotateRefreshToken(initialToken);
                successCount.incrementAndGet();
            } catch (ResponseStatusException ex) {
                if (ex.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                    unauthorizedCount.incrementAndGet();
                }
            } finally {
                if (rowLock.isHeldByCurrentThread()) {
                    rowLock.unlock();
                }
            }
            return null;
        };

        Future<Void> f1 = executor.submit(task);
        Future<Void> f2 = executor.submit(task);
        startLatch.countDown();
        f1.get(5, TimeUnit.SECONDS);
        f2.get(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertEquals(1, successCount.get());
        assertEquals(1, unauthorizedCount.get());
        assertTrue(storeByHash.values().stream().allMatch(t -> t.getRevokedAt() != null));
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
