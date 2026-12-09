package com.infraxen.cloud.dto;

import java.util.UUID;

public record CloudResourceGraphValidationFinding(
        String findingType,
        String severity,
        UUID sourceResourceId,
        UUID targetResourceId,
        String relationshipType,
        String message
) {
}
