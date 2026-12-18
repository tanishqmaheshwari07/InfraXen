package com.infraxen.cloud.actions;

import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.organization.entity.OrganizationRole;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionExecutionContractsTest {

    private final InfrastructureActionExecutionLifecyclePolicy lifecyclePolicy =
            new InfrastructureActionExecutionLifecyclePolicy();
    private final InfrastructureActionApprovalPolicy approvalPolicy =
            new InfrastructureActionApprovalPolicy();
    private final InfrastructureActionRegistry registry =
            new InfrastructureActionRegistry();

    @Test
    void executionStatus_terminalAndReconcilableSemanticsAreExact() {
        assertEquals(7, InfrastructureActionExecutionStatus.values().length);

        assertFalse(InfrastructureActionExecutionStatus.QUEUED.isTerminal());
        assertFalse(InfrastructureActionExecutionStatus.RUNNING.isTerminal());
        assertFalse(InfrastructureActionExecutionStatus.UNKNOWN.isTerminal());
        assertTrue(InfrastructureActionExecutionStatus.SUCCEEDED.isTerminal());
        assertTrue(InfrastructureActionExecutionStatus.FAILED.isTerminal());
        assertTrue(InfrastructureActionExecutionStatus.TIMED_OUT.isTerminal());
        assertTrue(InfrastructureActionExecutionStatus.CANCELLED.isTerminal());

        assertTrue(InfrastructureActionExecutionStatus.QUEUED.isActiveOrUncertain());
        assertTrue(InfrastructureActionExecutionStatus.RUNNING.isActiveOrUncertain());
        assertTrue(InfrastructureActionExecutionStatus.UNKNOWN.isActiveOrUncertain());
        assertFalse(InfrastructureActionExecutionStatus.SUCCEEDED.isActiveOrUncertain());

        assertTrue(InfrastructureActionExecutionStatus.UNKNOWN.isReconcilable());
        assertFalse(InfrastructureActionExecutionStatus.RUNNING.isReconcilable());
        assertFalse(InfrastructureActionExecutionStatus.FAILED.isReconcilable());
    }

    @Test
    void lifecyclePolicy_enforcesValidAndInvalidTransitionsFailClosed() {
        assertTrue(lifecyclePolicy.canTransition(null, InfrastructureActionExecutionStatus.QUEUED));
        assertFalse(lifecyclePolicy.canTransition(null, InfrastructureActionExecutionStatus.RUNNING));
        assertFalse(lifecyclePolicy.canTransition(InfrastructureActionExecutionStatus.QUEUED, null));

        assertTrue(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.QUEUED, InfrastructureActionExecutionStatus.RUNNING));
        assertTrue(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.QUEUED, InfrastructureActionExecutionStatus.CANCELLED));
        assertFalse(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.QUEUED, InfrastructureActionExecutionStatus.SUCCEEDED));

        assertTrue(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.RUNNING, InfrastructureActionExecutionStatus.SUCCEEDED));
        assertTrue(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.RUNNING, InfrastructureActionExecutionStatus.FAILED));
        assertTrue(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.RUNNING, InfrastructureActionExecutionStatus.TIMED_OUT));
        assertTrue(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.RUNNING, InfrastructureActionExecutionStatus.UNKNOWN));
        assertFalse(lifecyclePolicy.canTransition(
                InfrastructureActionExecutionStatus.RUNNING, InfrastructureActionExecutionStatus.CANCELLED));

        assertTrue(lifecyclePolicy.canReconcile(
                InfrastructureActionExecutionStatus.UNKNOWN, InfrastructureActionExecutionStatus.SUCCEEDED));
        assertTrue(lifecyclePolicy.canReconcile(
                InfrastructureActionExecutionStatus.UNKNOWN, InfrastructureActionExecutionStatus.FAILED));
        assertFalse(lifecyclePolicy.canReconcile(
                InfrastructureActionExecutionStatus.UNKNOWN, InfrastructureActionExecutionStatus.RUNNING));
        assertFalse(lifecyclePolicy.canReconcile(
                InfrastructureActionExecutionStatus.FAILED, InfrastructureActionExecutionStatus.SUCCEEDED));

        for (InfrastructureActionExecutionStatus terminal : Set.of(
                InfrastructureActionExecutionStatus.SUCCEEDED,
                InfrastructureActionExecutionStatus.FAILED,
                InfrastructureActionExecutionStatus.TIMED_OUT,
                InfrastructureActionExecutionStatus.CANCELLED)) {
            assertTrue(lifecyclePolicy.allowedTargets(terminal).isEmpty());
            assertThrows(IllegalStateException.class, () ->
                    lifecyclePolicy.requireValidTransition(terminal, InfrastructureActionExecutionStatus.QUEUED));
        }
    }

    @Test
    void featureFlagProperties_defaultDisabledAndFailClosed() {
        InfrastructureActionExecutionProperties props = new InfrastructureActionExecutionProperties();
        assertFalse(props.isExecutionEnabled());
        assertFalse(props.isActionExecutionEnabled(InfrastructureActionType.START_EC2_INSTANCE));

        props.setEnabled(true);
        assertFalse(props.isActionExecutionEnabled(InfrastructureActionType.START_EC2_INSTANCE));

        props.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));
        assertTrue(props.isActionExecutionEnabled(InfrastructureActionType.START_EC2_INSTANCE));
        assertFalse(props.isActionExecutionEnabled(InfrastructureActionType.DELETE_EBS_VOLUME));
        assertFalse(props.isActionExecutionEnabled(null));

        props.setEnabled(false);
        assertFalse(props.isActionExecutionEnabled(InfrastructureActionType.START_EC2_INSTANCE));
    }

    @Test
    void executionRequestDto_validatesConfirmationAndExpectedTarget() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();

            Set<ConstraintViolation<InfrastructureActionExecutionRequest>> unconfirmed =
                    validator.validate(new InfrastructureActionExecutionRequest(false, "i-0123", "start"));
            assertFalse(unconfirmed.isEmpty());

            Set<ConstraintViolation<InfrastructureActionExecutionRequest>> blankTarget =
                    validator.validate(new InfrastructureActionExecutionRequest(true, "  ", "start"));
            assertFalse(blankTarget.isEmpty());

            Set<ConstraintViolation<InfrastructureActionExecutionRequest>> valid =
                    validator.validate(new InfrastructureActionExecutionRequest(true, "i-0123", "Maintenance"));
            assertTrue(valid.isEmpty());
        }
    }

    @Test
    void executionCommandResultAndEligibility_enforceBoundaries() {
        InfrastructureActionDescriptor startDesc = registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE);
        UUID requesterId = UUID.randomUUID();
        UUID approverId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        InfrastructureActionApprovalPolicy.ServerSideExecutionContext approvedDisabledCtx =
                new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                        true,
                        true,
                        approverId,
                        OrganizationRole.ADMIN,
                        true,
                        startDesc,
                        InfrastructureActionStatus.VALIDATED_DRY_RUN,
                        requesterId,
                        new InfrastructureActionApprovalDecision(
                                InfrastructureActionApprovalStatus.APPROVED,
                                approverId,
                                OrganizationRole.ADMIN,
                                "Approved",
                                now.minusMinutes(5),
                                now.plusHours(1)
                        ),
                        false,
                        now
                );

        InfrastructureActionExecutionEligibility disabledEligibility = new InfrastructureActionExecutionEligibility(
                approvedDisabledCtx,
                InfrastructureActionLifecycleStatus.PLANNED,
                true,
                true,
                true,
                false,
                false
        );
        assertFalse(disabledEligibility.isEligible(approvalPolicy));

        assertThrows(IllegalArgumentException.class, () ->
                new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.QUEUED, null, null, null, Map.of()));

        InfrastructureActionExecutionCommand cmd = new InfrastructureActionExecutionCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                InfrastructureActionType.START_EC2_INSTANCE,
                UUID.randomUUID(),
                "i-0123",
                "EC2_INSTANCE",
                "123456789012",
                "ap-south-1",
                Map.of(),
                approvedDisabledCtx
        );
        InfrastructureActionExecutor testOnlyNoOp = new InfrastructureActionExecutor() {
            @Override
            public InfrastructureActionType supportedActionType() {
                return InfrastructureActionType.START_EC2_INSTANCE;
            }

            @Override
            public InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command) {
                return new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.FAILED,
                        "NOT_EXECUTED",
                        "EXECUTION_DISABLED",
                        "Execution is disabled",
                        Map.of("dryRun", true)
                );
            }
        };
        assertEquals(InfrastructureActionType.START_EC2_INSTANCE, testOnlyNoOp.supportedActionType());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, testOnlyNoOp.execute(cmd).outcomeStatus());
    }

    @Test
    void executorRegistry_handlesEmptyUniqueMissingAndRejectsDuplicateActionType() {
        ActionExecutionExecutorRegistry empty = new ActionExecutionExecutorRegistry();
        assertTrue(empty.findExecutor(InfrastructureActionType.START_EC2_INSTANCE).isEmpty());
        assertTrue(empty.findExecutor(null).isEmpty());

        InfrastructureActionExecutor startExecutor = new MockInfrastructureActionExecutor(
                InfrastructureActionType.START_EC2_INSTANCE,
                MockInfrastructureActionExecutor.MockOutcomeMode.SIMULATED_SUCCESS);
        ActionExecutionExecutorRegistry unique = new ActionExecutionExecutorRegistry(List.of(startExecutor));
        assertTrue(unique.findExecutor(InfrastructureActionType.START_EC2_INSTANCE).isPresent());
        assertTrue(unique.findExecutor(InfrastructureActionType.STOP_EC2_INSTANCE).isEmpty());

        InfrastructureActionExecutor duplicateStartExecutor = new MockInfrastructureActionExecutor(
                InfrastructureActionType.START_EC2_INSTANCE,
                MockInfrastructureActionExecutor.MockOutcomeMode.SIMULATED_FAILURE);
        IllegalStateException dupEx = assertThrows(IllegalStateException.class,
                () -> new ActionExecutionExecutorRegistry(List.of(startExecutor, duplicateStartExecutor)));
        assertTrue(dupEx.getMessage().contains("START_EC2_INSTANCE"));
    }
}
