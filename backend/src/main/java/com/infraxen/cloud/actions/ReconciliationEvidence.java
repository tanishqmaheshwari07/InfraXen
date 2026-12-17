package com.infraxen.cloud.actions;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Controlled evidence contract for reconciling an execution in {@code UNKNOWN} state.
 * Never triggers a retry or AWS mutation.
 */
public record ReconciliationEvidence(
        ReconciliationOutcome outcome,
        String evidenceSource,
        String observedTargetState,
        String summary,
        OffsetDateTime observedAt,
        Map<String, Object> evidenceMetadata
) {
    public enum ReconciliationOutcome {
        CONFIRMED_SUCCEEDED,
        CONFIRMED_FAILED,
        STILL_UNCERTAIN,
        INVALID_OR_INSUFFICIENT
    }

    public ReconciliationEvidence {
        evidenceMetadata = evidenceMetadata == null ? Map.of() : Map.copyOf(evidenceMetadata);
    }

    public boolean hasReliableEvidence(OffsetDateTime now) {
        if (outcome != ReconciliationOutcome.CONFIRMED_SUCCEEDED
                && outcome != ReconciliationOutcome.CONFIRMED_FAILED) {
            return false;
        }
        if (evidenceSource == null || evidenceSource.isBlank()) {
            return false;
        }
        if (observedTargetState == null || observedTargetState.isBlank()) {
            return false;
        }
        if (observedAt == null || (now != null && observedAt.isAfter(now))) {
            return false;
        }
        return true;
    }
}
