package com.infraxen.cloud.actions;

import java.util.List;
import java.util.Set;

public record InfrastructureActionDescriptor(
        InfrastructureActionType actionType,
        String expectedResourceType,
        boolean destructive,
        boolean disruptive,
        boolean securitySensitive,
        boolean requiresApproval,
        String requiredApprovalRole,
        String summaryTemplate,
        List<String> requiredParameterKeys,
        Set<String> allowedParameterKeys
) {
}
