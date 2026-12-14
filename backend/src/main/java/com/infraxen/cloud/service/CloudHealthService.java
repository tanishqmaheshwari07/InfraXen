package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudHealthOverviewResponse;
import com.infraxen.cloud.dto.CloudHealthTrendsResponse;

import java.util.UUID;

public interface CloudHealthService {

    CloudHealthOverviewResponse getHealthOverview(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId
    );

    default CloudHealthTrendsResponse getHealthTrends(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String range) {
        throw new UnsupportedOperationException("Health trends are not implemented");
    }
}
