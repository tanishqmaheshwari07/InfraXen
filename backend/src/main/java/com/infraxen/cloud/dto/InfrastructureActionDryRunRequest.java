package com.infraxen.cloud.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;
import java.util.UUID;

public record InfrastructureActionDryRunRequest(
        @NotBlank(message = "actionType is required")
        @Size(max = 80, message = "actionType must not exceed 80 characters")
        String actionType,

        @NotNull(message = "targetResourceId is required")
        UUID targetResourceId,

        @Size(max = 500, message = "reason must not exceed 500 characters")
        String reason,

        Map<String, Object> parameters
) {
}