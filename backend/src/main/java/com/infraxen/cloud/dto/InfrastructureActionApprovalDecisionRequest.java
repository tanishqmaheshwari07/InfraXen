package com.infraxen.cloud.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record InfrastructureActionApprovalDecisionRequest(
        @NotBlank(message = "decision is required")
        @Size(max = 20, message = "decision must not exceed 20 characters")
        String decision,

        @Size(max = 500, message = "reason must not exceed 500 characters")
        String reason
) {
}
