package com.infraxen.cloud.actions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionRegistryTest {

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();

    @Test
    void supportsAllExpectedPlanningActionsWithConservativeFlags() {
        assertEquals(4, registry.supportedActionTypes().size());

        InfrastructureActionDescriptor stopEc2 = registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE);
        assertEquals("EC2_INSTANCE", stopEc2.expectedResourceType());
        assertFalse(stopEc2.destructive());
        assertTrue(stopEc2.disruptive());
        assertTrue(stopEc2.requiresApproval());
        assertTrue(stopEc2.allowedParameterKeys().isEmpty());

        InfrastructureActionDescriptor startEc2 = registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE);
        assertEquals("EC2_INSTANCE", startEc2.expectedResourceType());
        assertTrue(startEc2.securitySensitive());
        assertTrue(startEc2.requiresApproval());

        InfrastructureActionDescriptor deleteEbs = registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME);
        assertEquals("EBS_VOLUME", deleteEbs.expectedResourceType());
        assertTrue(deleteEbs.destructive());
        assertTrue(deleteEbs.disruptive());
        assertTrue(deleteEbs.requiresApproval());

        InfrastructureActionDescriptor modifySg = registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS);
        assertEquals("SECURITY_GROUP", modifySg.expectedResourceType());
        assertTrue(modifySg.disruptive());
        assertTrue(modifySg.securitySensitive());
        assertTrue(modifySg.requiresApproval());
        assertEquals(4, modifySg.allowedParameterKeys().size());
    }

    @Test
    void rejectsUnsupportedOrBlankActionTypes() {
        assertTrue(registry.findDescriptor("TERMINATE_EC2_INSTANCE").isEmpty());
        assertTrue(registry.findDescriptor("DELETE_VPC").isEmpty());
        assertTrue(registry.findDescriptor("  ").isEmpty());
        assertTrue(registry.findDescriptor(null).isEmpty());
        assertTrue(registry.findDescriptor("stop_ec2_instance").isPresent());
        assertThrows(IllegalArgumentException.class, () -> registry.getDescriptor(null));
    }
}
