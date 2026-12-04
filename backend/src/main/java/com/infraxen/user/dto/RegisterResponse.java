
package com.infraxen.user.dto;

import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;
import java.util.UUID;

@Getter
@Builder
public class RegisterResponse {

    private UUID id;
    private String name;
    private String email;
    private OffsetDateTime createdAt;
}
