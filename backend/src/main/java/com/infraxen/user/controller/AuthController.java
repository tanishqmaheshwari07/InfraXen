
package com.infraxen.user.controller;

import com.infraxen.user.dto.LoginRequest;
import com.infraxen.user.dto.LoginResponse;
import com.infraxen.user.dto.RegisterRequest;
import com.infraxen.user.dto.RegisterResponse;
import com.infraxen.user.service.AuthService;
import com.infraxen.user.service.UserService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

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
}
