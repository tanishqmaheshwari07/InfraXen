package com.infraxen.cloud.actions;

import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Typed, fail-closed result of execution snapshot freshness and eligibility revalidation.
 */
public record ExecutionRevalidationResult(
        ExecutionRevalidationStatus status,
        boolean eligible,
        List<String> failureReasons,
        InfrastructureActionPlanResponse revalidatedDryRunPlan,
        OffsetDateTime evaluatedAt
) {
    public ExecutionRevalidationResult {
        Objects.requireNonNull(status, "status is required");
        Objects.requireNonNull(evaluatedAt, "evaluatedAt is required");
        failureReasons = failureReasons == null ? List.of() : List.copyOf(failureReasons);
        if (eligible && status != ExecutionRevalidationStatus.ELIGIBLE) {
            throw new IllegalArgumentException("eligible=true requires status=ELIGIBLE");
        }
        if (!eligible && failureReasons.isEmpty()) {
            throw new IllegalArgumentException("Ineligible result must include at least one failure reason");
        }
    }

    public static ExecutionRevalidationResult eligible(
            InfrastructureActionPlanResponse plan,
            OffsetDateTime evaluatedAt) {
        return new ExecutionRevalidationResult(
                ExecutionRevalidationStatus.ELIGIBLE,
                true,
                List.of(),
                plan,
                evaluatedAt
        );
    }

    public static ExecutionRevalidationResult ineligible(
            ExecutionRevalidationStatus status,
            List<String> reasons,
            InfrastructureActionPlanResponse plan,
            OffsetDateTime evaluatedAt) {
        if (status == null || status == ExecutionRevalidationStatus.ELIGIBLE) {
            throw new IllegalArgumentException("Ineligible status must be non-ELIGIBLE");
        }
        List<String> safeReasons = (reasons == null || reasons.isEmpty())
                ? List.of("Execution revalidation failed closed.")
                : reasons;
        return new ExecutionRevalidationResult(
                status,
                false,
                safeReasons,
                plan,
                evaluatedAt
        );
    }
}
