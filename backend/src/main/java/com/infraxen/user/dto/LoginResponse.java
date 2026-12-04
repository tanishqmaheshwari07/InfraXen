
package com.infraxen.user.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.UUID;

@Getter
@Builder
public class LoginResponse {

    private UUID id;
    private String name;
    private String email;

    private String accessToken;
    private String refreshToken;
    private String tokenType;

    private long expiresIn;
}
