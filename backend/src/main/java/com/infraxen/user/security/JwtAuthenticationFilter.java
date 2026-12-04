package com.infraxen.user.security;

import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import com.infraxen.user.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7).trim();

        if (!token.isEmpty() && SecurityContextHolder.getContext().getAuthentication() == null) {
            Claims claims = null;
            UUID userId = null;
            try {
                claims = jwtService.validateAndExtractClaims(token);
                userId = UUID.fromString(claims.getSubject());
            } catch (JwtException | IllegalArgumentException exception) {
                SecurityContextHolder.clearContext();
                log.debug("SECURITY_EVENT=JWT_VALIDATION_FAILED reason={}",
                        exception.getClass().getSimpleName());
            }

            if (userId != null) {
                User user = userRepository.findById(userId).orElse(null);

                if (user != null && user.isEnabled()) {
                    if (isIssuedBeforePasswordChange(claims, user)) {
                        SecurityContextHolder.clearContext();
                        log.debug("SECURITY_EVENT=STALE_JWT_AFTER_PASSWORD_CHANGE userId={}", user.getId());
                    } else {
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(
                                        user,
                                        null,
                                        Collections.emptyList()
                                );

                        authentication.setDetails(
                                new WebAuthenticationDetailsSource()
                                        .buildDetails(request)
                        );

                        SecurityContextHolder.getContext()
                                .setAuthentication(authentication);
                    }
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean isIssuedBeforePasswordChange(Claims claims, User user) {
        if (user.getPasswordChangedAt() == null || claims.getIssuedAt() == null) {
            return false;
        }
        return claims.getIssuedAt().toInstant().isBefore(
                user.getPasswordChangedAt().toInstant().truncatedTo(ChronoUnit.SECONDS)
        );
    }
}
