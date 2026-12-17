package com.infraxen.cloud.actions;

/**
 * Internal SPI for executing a single allowlisted, server-validated
 * {@link InfrastructureActionType}. Implementations must never accept arbitrary
 * client operations, shell/CLI/Terraform payloads, or bypass approval policy.
 */
public interface InfrastructureActionExecutor {

    InfrastructureActionType supportedActionType();

    InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command);
}
