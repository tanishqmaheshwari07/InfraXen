package com.infraxen.cloud.actions;

/**
 * Persistent lifecycle states for a planned infrastructure action request.
 * No execution or approval decision state is represented here in Chunk 3.2.
 */
public enum InfrastructureActionLifecycleStatus {
    PLANNED,
    CANCELLED,
    EXPIRED
}
