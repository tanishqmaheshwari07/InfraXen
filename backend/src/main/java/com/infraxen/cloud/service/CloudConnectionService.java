package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;

import java.util.List;
import java.util.UUID;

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
}