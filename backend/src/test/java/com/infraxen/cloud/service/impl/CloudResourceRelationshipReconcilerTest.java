package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CloudResourceRelationshipReconcilerTest {

    @Mock
    private CloudResourceRelationshipRepository relationshipRepository;

    @InjectMocks
    private CloudResourceRelationshipReconciler reconciler;

    private UUID orgId;
    private UUID connectionId;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
    }

    @Test
    void reconcileForConnection_extractsVpcAndVolumeEdgesAndSkipsMissingTargets() {
        CloudResource vpc = resource("VPC", "vpc-001", "ACTIVE", Map.of());
        CloudResource ec2 = resource("EC2_INSTANCE", "i-001", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "subnetId", "subnet-undiscovered",
                "securityGroupIds", List.of("sg-undiscovered")
        ));
        CloudResource ec2MissingVpc = resource("EC2_INSTANCE", "i-002", "ACTIVE", Map.of(
                "vpcId", "vpc-missing"
        ));
        CloudResource ebs = resource("EBS_VOLUME", "vol-001", "ACTIVE", Map.of(
                "attachedInstanceIds", List.of("i-001", "i-missing")
        ));

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of());

        reconciler.reconcileForConnection(orgId, connectionId, List.of(vpc, ec2, ec2MissingVpc, ebs));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CloudResourceRelationship>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(relationshipRepository).saveAll(savedCaptor.capture());

        List<CloudResourceRelationship> saved = savedCaptor.getValue();
        assertEquals(2, saved.size());

        CloudResourceRelationship vpcEdge = saved.stream()
                .filter(r -> CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC.equals(r.getRelationshipType()))
                .findFirst().orElseThrow();
        assertEquals(ec2.getId(), vpcEdge.getSourceResourceId());
        assertEquals(vpc.getId(), vpcEdge.getTargetResourceId());

        CloudResourceRelationship ebsEdge = saved.stream()
                .filter(r -> CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME.equals(r.getRelationshipType()))
                .findFirst().orElseThrow();
        assertEquals(ec2.getId(), ebsEdge.getSourceResourceId());
        assertEquals(ebs.getId(), ebsEdge.getTargetResourceId());
    }

    @Test
    void reconcileForConnection_repeatedDiscoveryDoesNotDuplicateExistingEdges() {
        CloudResource vpc = resource("VPC", "vpc-001", "ACTIVE", Map.of());
        CloudResource ec2 = resource("EC2_INSTANCE", "i-001", "ACTIVE", Map.of("vpcId", "vpc-001"));

        CloudResourceRelationship existing = new CloudResourceRelationship();
        existing.setId(UUID.randomUUID());
        existing.setOrganizationId(orgId);
        existing.setCloudConnectionId(connectionId);
        existing.setSourceResourceId(ec2.getId());
        existing.setTargetResourceId(vpc.getId());
        existing.setRelationshipType(CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC);
        existing.setMetadata(Map.of("vpcId", "vpc-001"));

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of(existing));

        reconciler.reconcileForConnection(orgId, connectionId, List.of(vpc, ec2));

        verify(relationshipRepository, never()).saveAll(any());
        verify(relationshipRepository, never()).deleteAll(any());
    }

    @Test
    void reconcileForConnection_deletesObsoleteAndStaleResourceEdges() {
        CloudResource staleVpc = resource("VPC", "vpc-001", "STALE", Map.of());
        CloudResource ec2 = resource("EC2_INSTANCE", "i-001", "ACTIVE", Map.of("vpcId", "vpc-001"));

        CloudResourceRelationship obsolete = new CloudResourceRelationship();
        obsolete.setId(UUID.randomUUID());
        obsolete.setOrganizationId(orgId);
        obsolete.setCloudConnectionId(connectionId);
        obsolete.setSourceResourceId(ec2.getId());
        obsolete.setTargetResourceId(staleVpc.getId());
        obsolete.setRelationshipType(CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC);
        obsolete.setMetadata(Map.of("vpcId", "vpc-001"));

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of(obsolete));

        reconciler.reconcileForConnection(orgId, connectionId, List.of(staleVpc, ec2));

        verify(relationshipRepository).deleteAll(List.of(obsolete));
        verify(relationshipRepository, never()).saveAll(any());
    }

    @Test
    void reconcileForConnection_ignoresCrossConnectionDeletedAndMalformedMetadataResources() {
        CloudResource vpcOtherConn = resource("VPC", "vpc-001", "ACTIVE", Map.of());
        vpcOtherConn.setCloudConnectionId(UUID.randomUUID());

        CloudResource deletedVpc = resource("VPC", "vpc-del", "DELETED", Map.of());
        CloudResource ec2Malformed = resource("EC2_INSTANCE", "i-bad", "ACTIVE", Map.of("vpcId", 12345));
        CloudResource ec2NullDetails = resource("EC2_INSTANCE", "i-null", "ACTIVE", null);
        CloudResource ec2TargetsOtherConn = resource("EC2_INSTANCE", "i-cross", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource ebsMalformed = resource("EBS_VOLUME", "vol-bad", "ACTIVE", Map.of("attachedInstanceIds", "not-a-list"));

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of());

        reconciler.reconcileForConnection(
                orgId,
                connectionId,
                List.of(vpcOtherConn, deletedVpc, ec2Malformed, ec2NullDetails, ec2TargetsOtherConn, ebsMalformed)
        );

        verify(relationshipRepository, never()).saveAll(any());
        verify(relationshipRepository, never()).deleteAll(any());
    }

    private CloudResource resource(String type, String externalId, String lifecycleStatus, Map<String, Object> details) {
        CloudResource r = new CloudResource();
        r.setId(UUID.randomUUID());
        r.setCloudConnectionId(connectionId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(externalId);
        r.setRegion("us-east-1");
        r.setLifecycleStatus(lifecycleStatus);
        r.setDetails(details);
        return r;
    }
}
