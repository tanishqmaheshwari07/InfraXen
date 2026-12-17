package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;

import java.util.UUID;

public interface InfrastructureActionService {

    InfrastructureActionPlanResponse dryRunAction(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            InfrastructureActionDryRunRequest request
    );
}
