package com.infraxen.cloud.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateCloudConnectionRequest(

        @NotBlank(message = "Connection name is required")
        @Size(max = 100, message = "Connection name cannot exceed 100 characters")
        String connectionName,

        @NotBlank(message = "AWS Role ARN is required")
        @Size(max = 2048, message = "Role ARN is too long")
        String roleArn,

        @NotBlank(message = "AWS region is required")
        @Size(max = 50, message = "Region cannot exceed 50 characters")
        String region

) {
}
 