package com.infraxen.cloud.dto;

import jakarta.validation.constraints.NotBlank;

public record UpdateCloudFindingStatusRequest(
        @NotBlank(message = "status is required")
        String status
) {
}
