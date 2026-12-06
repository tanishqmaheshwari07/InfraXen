package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudConnection;

import java.time.OffsetDateTime;
import java.util.UUID;

public record CloudConnectionSetupResponse(
        UUID id,
        String provider,
        String connectionName,
        String roleArn,
        String region,
        String accountId,
        String status,
        OffsetDateTime lastVerifiedAt,
        OffsetDateTime createdAt,
        String externalId
) {

    public static CloudConnectionSetupResponse fromEntity(
            CloudConnection connection
    ) {
        return new CloudConnectionSetupResponse(
                connection.getId(),
                connection.getProvider(),
                connection.getConnectionName(),
                connection.getRoleArn(),
                connection.getRegion(),
                connection.getAccountId(),
                connection.getStatus(),
                connection.getLastVerifiedAt(),
                connection.getCreatedAt(),
                connection.getExternalId()
        );
    }
}