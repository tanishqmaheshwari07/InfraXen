package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import java.util.UUID;
import java.util.List;

public interface CloudConnectionService {

    CloudConnectionResponse createConnection(
            UUID userId,
            UUID organizationId,
            CreateCloudConnectionRequest request
    );

    List<CloudConnectionResponse> getConnections(
            UUID userId,
            UUID organizationId
    );

    CloudConnectionResponse verifyConnection(
        UUID userId,
        UUID organizationId,
        UUID connectionId
    );
}