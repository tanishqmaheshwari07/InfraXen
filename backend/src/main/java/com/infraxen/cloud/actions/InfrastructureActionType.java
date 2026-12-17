package com.infraxen.cloud.actions;

/**
 * Planning-only infrastructure action types supported by the dry-run engine.
 * These represent intended operations for validation and impact estimation only;
 * no AWS mutation or execution is implemented.
 */
public enum InfrastructureActionType {
    STOP_EC2_INSTANCE,
    START_EC2_INSTANCE,
    DELETE_EBS_VOLUME,
    MODIFY_SECURITY_GROUP_INGRESS
}
