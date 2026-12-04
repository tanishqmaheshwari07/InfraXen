package com.infraxen.user.dto;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class ChangePasswordResponse {

    private String message;
}
