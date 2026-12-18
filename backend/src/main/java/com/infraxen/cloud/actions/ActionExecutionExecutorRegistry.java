package com.infraxen.cloud.actions;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Deterministic registry of {@link InfrastructureActionExecutor} implementations.
 * Fails closed ({@link Optional#empty()}) for any unsupported or unregistered action type.
 */
@Component
public class ActionExecutionExecutorRegistry {

    private final Map<InfrastructureActionType, InfrastructureActionExecutor> executors;

    public ActionExecutionExecutorRegistry() {
        this(List.of());
    }

    @Autowired
    public ActionExecutionExecutorRegistry(List<InfrastructureActionExecutor> registeredExecutors) {
        EnumMap<InfrastructureActionType, InfrastructureActionExecutor> map =
                new EnumMap<>(InfrastructureActionType.class);
        if (registeredExecutors != null) {
            for (InfrastructureActionExecutor executor : registeredExecutors) {
                if (executor != null && executor.supportedActionType() != null) {
                    InfrastructureActionExecutor previous =
                            map.putIfAbsent(executor.supportedActionType(), executor);
                    if (previous != null) {
                        throw new IllegalStateException(
                                "Duplicate InfrastructureActionExecutor registered for actionType="
                                        + executor.supportedActionType()
                        );
                    }
                }
            }
        }
        this.executors = Map.copyOf(map);
    }

    public Optional<InfrastructureActionExecutor> findExecutor(InfrastructureActionType actionType) {
        if (actionType == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(executors.get(actionType));
    }
}
