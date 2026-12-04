package com.infraxen.user.service;

import com.infraxen.user.dto.RegisterRequest;
import com.infraxen.user.dto.RegisterResponse;

public interface UserService {

    RegisterResponse registerUser(RegisterRequest request);
}
