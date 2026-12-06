package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CloudConnectionSetupResponse;
import com.infraxen.cloud.dto.CloudConnectionSyncStatusResponse;
import com.infraxen.cloud.dto.CloudSyncHistoryResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.dto.PagedResponse;

import java.util.List;
import java.util.UUID;

public interface CloudConnectionService {

    CloudConnectionSetupResponse createConnection(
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

    CloudConnectionSyncStatusResponse getSyncStatus(
            UUID userId,
            UUID organizationId,
            UUID connectionId
    );

    PagedResponse<CloudSyncHistoryResponse> getSyncHistory(
            UUID userId,
            UUID organizationId,
            UUID connectionId,
            int page,
            int size,
            String sortBy,
            String direction
    );

    CloudSyncHistoryResponse getSyncRunDetails(
            UUID userId,
            UUID organizationId,
            UUID connectionId,
            UUID syncRunId
    );
}