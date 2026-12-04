package com.infraxen.user.security;

import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import com.infraxen.user.service.JwtService;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.impl.DefaultClaims;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock
    private JwtService jwtService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private FilterChain filterChain;

    @InjectMocks
    private JwtAuthenticationFilter filter;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilterInternal_validJwt_setsAuthenticationContext() throws Exception {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("auth@infraxen.io");
        user.setEnabled(true);

        DefaultClaims claims = new DefaultClaims(Map.of("sub", userId.toString()));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer valid.jwt.token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(jwtService.validateAndExtractClaims("valid.jwt.token")).thenReturn(claims);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        filter.doFilterInternal(request, response, filterChain);

        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(user, SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void doFilterInternal_invalidJwt_clearsContextAndContinues() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer malformed.jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(jwtService.validateAndExtractClaims("malformed.jwt"))
                .thenThrow(new JwtException("Malformed"));

        filter.doFilterInternal(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(userRepository);
    }

    @Test
    void doFilterInternal_unexpectedDatabaseError_isNotSilentlySwallowed() {
        UUID userId = UUID.randomUUID();
        DefaultClaims claims = new DefaultClaims(Map.of("sub", userId.toString()));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer valid.jwt.token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(jwtService.validateAndExtractClaims("valid.jwt.token")).thenReturn(claims);
        when(userRepository.findById(userId)).thenThrow(new IllegalStateException("DB unavailable"));

        assertThrows(
                IllegalStateException.class,
                () -> filter.doFilterInternal(request, response, filterChain)
        );
    }

    @Test
    void doFilterInternal_disabledUser_doesNotSetAuthentication() throws Exception {
        UUID userId = UUID.randomUUID();
        User disabledUser = new User();
        disabledUser.setId(userId);
        disabledUser.setEmail("disabled@infraxen.io");
        disabledUser.setEnabled(false);

        DefaultClaims claims = new DefaultClaims(Map.of("sub", userId.toString()));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer valid.jwt.token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(jwtService.validateAndExtractClaims("valid.jwt.token")).thenReturn(claims);
        when(userRepository.findById(userId)).thenReturn(Optional.of(disabledUser));

        filter.doFilterInternal(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void doFilterInternal_jwtIssuedBeforePasswordChange_rejectsStaleToken() throws Exception {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("auth@infraxen.io");
        user.setEnabled(true);
        user.setPasswordChangedAt(OffsetDateTime.now());

        DefaultClaims claims = new DefaultClaims(Map.of(
                "sub", userId.toString(),
                "iat", Date.from(Instant.now().minusSeconds(60)).getTime() / 1000L
        ));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer stale.jwt.token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(jwtService.validateAndExtractClaims("stale.jwt.token")).thenReturn(claims);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        filter.doFilterInternal(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(request, response);
    }
}
