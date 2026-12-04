
package com.infraxen.user.service;

import com.infraxen.user.dto.LoginRequest;
import com.infraxen.user.dto.LoginResponse;

public interface AuthService {

    LoginResponse login(LoginRequest request);
}
