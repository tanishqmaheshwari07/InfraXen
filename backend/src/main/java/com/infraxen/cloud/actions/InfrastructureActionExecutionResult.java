package com.infraxen.cloud.actions;

import java.util.Map;
import java.util.Objects;

/**
 * Strongly typed outcome returned by an {@link InfrastructureActionExecutor}.
 * Only post-run outcomes ({@code SUCCEEDED}, {@code FAILED}, {@code TIMED_OUT}, {@code UNKNOWN})
 * are valid executor results.
 */
public record InfrastructureActionExecutionResult(
        InfrastructureActionExecutionStatus outcomeStatus,
        String verificationStatus,
        String failureCode,
        String failureMessage,
        Map<String, Object> sanitizedResultMetadata
) {
    public InfrastructureActionExecutionResult {
        Objects.requireNonNull(outcomeStatus, "outcomeStatus is required");
        if (outcomeStatus != InfrastructureActionExecutionStatus.SUCCEEDED
                && outcomeStatus != InfrastructureActionExecutionStatus.FAILED
                && outcomeStatus != InfrastructureActionExecutionStatus.TIMED_OUT
                && outcomeStatus != InfrastructureActionExecutionStatus.UNKNOWN) {
            throw new IllegalArgumentException("Invalid executor outcomeStatus: " + outcomeStatus);
        }
        sanitizedResultMetadata = sanitizedResultMetadata == null
                ? Map.of()
                : Map.copyOf(sanitizedResultMetadata);
    }
}
