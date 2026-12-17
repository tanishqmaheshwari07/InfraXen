package com.infraxen.cloud.actions;

import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic state-machine policy for {@link InfrastructureActionExecutionStatus}.
 * All unspecified or null transitions fail closed.
 */
@Component
public class InfrastructureActionExecutionLifecyclePolicy {

    private static final Set<InfrastructureActionExecutionStatus>
            RECONCILIATION_TARGETS = EnumSet.of(
                    InfrastructureActionExecutionStatus.SUCCEEDED,
                    InfrastructureActionExecutionStatus.FAILED
            );

    private static final Map<InfrastructureActionExecutionStatus, Set<InfrastructureActionExecutionStatus>>
            ALLOWED_TRANSITIONS = buildTransitions();

    private static Map<InfrastructureActionExecutionStatus, Set<InfrastructureActionExecutionStatus>> buildTransitions() {
        EnumMap<InfrastructureActionExecutionStatus, Set<InfrastructureActionExecutionStatus>> map =
                new EnumMap<>(InfrastructureActionExecutionStatus.class);

        map.put(
                InfrastructureActionExecutionStatus.QUEUED,
                EnumSet.of(
                        InfrastructureActionExecutionStatus.RUNNING,
                        InfrastructureActionExecutionStatus.CANCELLED
                )
        );
        map.put(
                InfrastructureActionExecutionStatus.RUNNING,
                EnumSet.of(
                        InfrastructureActionExecutionStatus.SUCCEEDED,
                        InfrastructureActionExecutionStatus.FAILED,
                        InfrastructureActionExecutionStatus.TIMED_OUT,
                        InfrastructureActionExecutionStatus.UNKNOWN
                )
        );
        map.put(
                InfrastructureActionExecutionStatus.UNKNOWN,
                EnumSet.copyOf(RECONCILIATION_TARGETS)
        );
        map.put(InfrastructureActionExecutionStatus.SUCCEEDED, EnumSet.noneOf(InfrastructureActionExecutionStatus.class));
        map.put(InfrastructureActionExecutionStatus.FAILED, EnumSet.noneOf(InfrastructureActionExecutionStatus.class));
        map.put(InfrastructureActionExecutionStatus.TIMED_OUT, EnumSet.noneOf(InfrastructureActionExecutionStatus.class));
        map.put(InfrastructureActionExecutionStatus.CANCELLED, EnumSet.noneOf(InfrastructureActionExecutionStatus.class));
        return Map.copyOf(map);
    }

    public boolean canTransition(
            InfrastructureActionExecutionStatus from,
            InfrastructureActionExecutionStatus to) {
        if (to == null) {
            return false;
        }
        if (from == null) {
            return to == InfrastructureActionExecutionStatus.QUEUED;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public void requireValidTransition(
            InfrastructureActionExecutionStatus from,
            InfrastructureActionExecutionStatus to) {
        if (!canTransition(from, to)) {
            throw new IllegalStateException(
                    "Invalid infrastructure action execution transition: " + from + " -> " + to
            );
        }
    }

    public boolean canReconcile(
            InfrastructureActionExecutionStatus from,
            InfrastructureActionExecutionStatus to) {
        return from == InfrastructureActionExecutionStatus.UNKNOWN
                && to != null
                && RECONCILIATION_TARGETS.contains(to);
    }

    public Set<InfrastructureActionExecutionStatus> allowedTargets(
            InfrastructureActionExecutionStatus from) {
        if (from == null) {
            return EnumSet.of(InfrastructureActionExecutionStatus.QUEUED);
        }
        Set<InfrastructureActionExecutionStatus> targets = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        return targets.isEmpty() ? Set.of() : EnumSet.copyOf(targets);
    }
}
