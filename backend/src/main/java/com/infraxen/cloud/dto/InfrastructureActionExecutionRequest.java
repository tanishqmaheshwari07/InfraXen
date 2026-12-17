package com.infraxen.cloud.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Explicit user intent to trigger execution of an already-approved persisted action request.
 * Callers cannot supply credentials, role ARNs, actor roles, approval status,
 * target resource replacements, or modified action parameters.
 */
public record InfrastructureActionExecutionRequest(
        @AssertTrue(message = "confirmExecution must be true")
        boolean confirmExecution,

        @NotBlank(message = "expectedTargetExternalResourceId is required")
        @Size(max = 255, message = "expectedTargetExternalResourceId must not exceed 255 characters")
        String expectedTargetExternalResourceId,

        @Size(max = 500, message = "reason must not exceed 500 characters")
        String reason
) {
}
