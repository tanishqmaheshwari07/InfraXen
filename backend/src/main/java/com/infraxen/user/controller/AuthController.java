
package com.infraxen.user.controller;

import com.infraxen.user.dto.ChangePasswordRequest;
import com.infraxen.user.dto.ChangePasswordResponse;
import com.infraxen.user.dto.LoginRequest;
import com.infraxen.user.dto.LoginResponse;
import com.infraxen.user.dto.LogoutRequest;
import com.infraxen.user.dto.LogoutResponse;
import com.infraxen.user.dto.RefreshRequest;
import com.infraxen.user.dto.RefreshResponse;
import com.infraxen.user.dto.RegisterRequest;
import com.infraxen.user.dto.RegisterResponse;
import com.infraxen.user.entity.User;
import com.infraxen.user.service.AuthService;
import com.infraxen.user.service.UserService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final AuthService authService;

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(
            @Valid @RequestBody RegisterRequest request) {

        return userService.registerUser(request);
    }

    @PostMapping("/login")
    public LoginResponse login(
            @Valid @RequestBody LoginRequest request) {

        return authService.login(request);
    }

    @PostMapping("/refresh")
    public RefreshResponse refresh(
            @Valid @RequestBody RefreshRequest request) {

        return authService.refresh(request);
    }

    @PostMapping("/logout")
    public LogoutResponse logout(
            @Valid @RequestBody LogoutRequest request) {

        return authService.logout(request);
    }

    @PostMapping("/logout-all")
    public LogoutResponse logoutAll(
            @AuthenticationPrincipal User authenticatedUser) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        return authService.logoutAll(authenticatedUser.getId());
    }

    @PostMapping("/change-password")
    public ChangePasswordResponse changePassword(
            @AuthenticationPrincipal User authenticatedUser,
            @Valid @RequestBody ChangePasswordRequest request) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        return authService.changePassword(authenticatedUser.getId(), request);
    }
}
