package com.infraxen.user.service;

import com.infraxen.user.dto.ChangePasswordRequest;
import com.infraxen.user.dto.ChangePasswordResponse;
import com.infraxen.user.dto.LoginRequest;
import com.infraxen.user.dto.LoginResponse;
import com.infraxen.user.dto.LogoutRequest;
import com.infraxen.user.dto.LogoutResponse;
import com.infraxen.user.dto.RefreshRequest;
import com.infraxen.user.dto.RefreshResponse;

import java.util.UUID;

public interface AuthService {

    LoginResponse login(LoginRequest request);

    RefreshResponse refresh(RefreshRequest request);

    LogoutResponse logout(LogoutRequest request);

    LogoutResponse logoutAll(UUID userId);

    ChangePasswordResponse changePassword(UUID userId, ChangePasswordRequest request);
}
