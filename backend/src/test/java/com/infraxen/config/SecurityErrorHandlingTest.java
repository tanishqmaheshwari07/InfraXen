package com.infraxen.config;

import com.infraxen.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SecurityErrorHandlingTest {

    @Test
    void authenticationEntryPoint_returns401JsonWithoutLeakingDetails() throws Exception {
        RestAuthenticationEntryPoint entryPoint = new RestAuthenticationEntryPoint();
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request,
                response,
                new InsufficientAuthenticationException("Sensitive internal reason")
        );

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentType().startsWith("application/json"));
        String body = response.getContentAsString();
        assertTrue(body.contains("\"status\":401"));
        assertTrue(body.contains("\"error\":\"Unauthorized\""));
        assertTrue(body.contains("Authentication is required to access this resource"));
        assertFalse(body.contains("Sensitive internal reason"));
    }

    @Test
    void accessDeniedHandler_returns403Json() throws Exception {
        RestAccessDeniedHandler handler = new RestAccessDeniedHandler();
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.handle(
                request,
                response,
                new AccessDeniedException("Denied")
        );

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentType().startsWith("application/json"));
        String body = response.getContentAsString();
        assertTrue(body.contains("\"status\":403"));
        assertTrue(body.contains("\"error\":\"Forbidden\""));
        assertTrue(body.contains("You do not have permission to access this resource"));
    }

    @Test
    void globalExceptionHandler_handlesTypeMismatchIllegalArgumentAndUnexpectedErrorsSafely() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        var mismatch = new MethodArgumentTypeMismatchException(
                "not-a-uuid", UUID.class, "organizationId", null, new IllegalArgumentException("bad uuid"));
        var mismatchRes = handler.handleTypeMismatch(mismatch);
        assertEquals(400, mismatchRes.getStatusCode().value());
        assertEquals("Invalid value for organizationId", mismatchRes.getBody().get("message"));

        var illegalArgRes = handler.handleIllegalArgument(new IllegalArgumentException("Password > 72 bytes"));
        assertEquals(400, illegalArgRes.getStatusCode().value());
        assertEquals("Invalid request parameter or payload", illegalArgRes.getBody().get("message"));

        var unexpectedRes = handler.handleUnexpectedException(new RuntimeException("SQL internal stack"));
        assertEquals(500, unexpectedRes.getStatusCode().value());
        assertEquals("An unexpected error occurred", unexpectedRes.getBody().get("message"));
    }
}
