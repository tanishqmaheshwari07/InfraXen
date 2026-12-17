package com.infraxen.cloud.actions;

import java.util.Map;
import java.util.Objects;

/**
 * Test- and development-only mock {@link InfrastructureActionExecutor}.
 * Intentionally NOT registered as a Spring production bean so it can never be
 * selected as a real AWS executor. Performs zero AWS SDK, CLI, or shell calls.
 */
public final class MockInfrastructureActionExecutor implements InfrastructureActionExecutor {

    public enum MockOutcomeMode {
        SIMULATED_SUCCESS,
        SIMULATED_FAILURE,
        SIMULATED_TIMEOUT,
        SIMULATED_UNKNOWN
    }

    private final InfrastructureActionType actionType;
    private final MockOutcomeMode mode;

    public MockInfrastructureActionExecutor(
            InfrastructureActionType actionType,
            MockOutcomeMode mode) {
        this.actionType = Objects.requireNonNull(actionType, "actionType is required");
        this.mode = Objects.requireNonNull(mode, "mode is required");
    }

    @Override
    public InfrastructureActionType supportedActionType() {
        return actionType;
    }

    @Override
    public InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command) {
        Objects.requireNonNull(command, "command is required");
        if (command.actionType() != actionType) {
            throw new IllegalArgumentException("Command actionType does not match mock executor type");
        }

        return switch (mode) {
            case SIMULATED_SUCCESS -> new InfrastructureActionExecutionResult(
                    InfrastructureActionExecutionStatus.SUCCEEDED,
                    "MOCK_SIMULATED_ONLY",
                    null,
                    null,
                    Map.of(
                            "mockExecutor", true,
                            "simulated", true,
                            "realAwsExecuted", false,
                            "actionType", command.actionType().name(),
                            "targetExternalResourceId", command.targetExternalResourceId(),
                            "notice", "Simulated mock execution only; no AWS API calls were performed."
                    )
            );
            case SIMULATED_FAILURE -> new InfrastructureActionExecutionResult(
                    InfrastructureActionExecutionStatus.FAILED,
                    "MOCK_SIMULATED_FAILURE",
                    "MOCK_EXECUTION_FAILED",
                    "Simulated mock execution failure; no AWS API calls were performed.",
                    Map.of("mockExecutor", true, "simulated", true, "realAwsExecuted", false)
            );
            case SIMULATED_TIMEOUT -> new InfrastructureActionExecutionResult(
                    InfrastructureActionExecutionStatus.TIMED_OUT,
                    "MOCK_SIMULATED_TIMEOUT",
                    "MOCK_EXECUTION_TIMED_OUT",
                    "Simulated mock execution timeout; no AWS API calls were performed.",
                    Map.of("mockExecutor", true, "simulated", true, "realAwsExecuted", false)
            );
            case SIMULATED_UNKNOWN -> new InfrastructureActionExecutionResult(
                    InfrastructureActionExecutionStatus.UNKNOWN,
                    "MOCK_SIMULATED_UNKNOWN",
                    "MOCK_EXECUTION_OUTCOME_UNKNOWN",
                    "Simulated mock uncertain outcome; no AWS API calls were performed.",
                    Map.of("mockExecutor", true, "simulated", true, "realAwsExecuted", false)
            );
        };
    }
}
