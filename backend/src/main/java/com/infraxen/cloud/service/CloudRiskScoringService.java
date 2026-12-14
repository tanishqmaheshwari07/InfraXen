package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;

import java.util.UUID;

public interface CloudRiskScoringService {

    CloudRiskScoreResponse getRiskScore(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId
    );
}
