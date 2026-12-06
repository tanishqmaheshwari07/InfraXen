package com.infraxen.cloud.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCloudConnectionRequest(

        @NotBlank(message = "Connection name is required")
        @Size(max = 100, message = "Connection name cannot exceed 100 characters")
        String connectionName,

        @NotBlank(message = "AWS Role ARN is required")
        @Size(max = 2048, message = "Role ARN is too long")
        @Pattern(
                regexp = "^arn:aws[a-z-]*:iam::\\d{12}:role/.+$",
                message = "Invalid AWS IAM Role ARN format"
        )
        String roleArn,

        @NotBlank(message = "AWS region is required")
        @Size(max = 50, message = "Region cannot exceed 50 characters")
        @Pattern(
                regexp = "^[a-z]{2}(-[a-z]+)+-\\d+$",
                message = "Invalid AWS region format"
        )
        String region

) {
}
