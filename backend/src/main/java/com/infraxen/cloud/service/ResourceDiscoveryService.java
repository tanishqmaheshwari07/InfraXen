package com.infraxen.cloud.service;

import com.infraxen.cloud.entity.CloudResource;

import java.util.List;
import java.util.UUID;

public interface ResourceDiscoveryService {

    List<CloudResource> discoverResources(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId
    );

    List<CloudResource> discoverResourcesForJob(
            UUID jobId,
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId
    );
}
