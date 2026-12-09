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

    @Test
    void reconcileForConnection_extractsEc2SubnetMultipleSecurityGroupsAndSubnetVpcEdges() {
        CloudResource vpc = resource("VPC", "vpc-001", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-001", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource sg1 = resource("SECURITY_GROUP", "sg-001", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource sg2 = resource("SECURITY_GROUP", "sg-002", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-001", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "subnetId", "subnet-001",
                "securityGroupIds", List.of("sg-001", "sg-002", "sg-missing")
        ));

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of());

        reconciler.reconcileForConnection(orgId, connectionId, List.of(vpc, subnet, sg1, sg2, ec2));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CloudResourceRelationship>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(relationshipRepository).saveAll(savedCaptor.capture());

        List<CloudResourceRelationship> saved = savedCaptor.getValue();
        assertEquals(7, saved.size());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC.equals(r.getRelationshipType())).count());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET.equals(r.getRelationshipType())).count());
        assertEquals(2, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP.equals(r.getRelationshipType())).count());
        assertEquals(3, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC.equals(r.getRelationshipType())).count());
    }

    @Test
    void reconcileForConnection_extractsNetworkInfrastructureEdgesAndSkipsUnsupportedRouteTargets() {
        CloudResource vpc = resource("VPC", "vpc-001", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-001", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource sg1 = resource("SECURITY_GROUP", "sg-001", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource sg2 = resource("SECURITY_GROUP", "sg-002", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-001", "ACTIVE", Map.of());
        CloudResource eni = resource("NETWORK_INTERFACE", "eni-001", "ACTIVE", Map.of(
                "attachedInstanceId", "i-001",
                "subnetId", "subnet-001",
                "vpcId", "vpc-001",
                "securityGroupIds", List.of("sg-001", "sg-002", "sg-missing")
        ));
        CloudResource igw = resource("INTERNET_GATEWAY", "igw-001", "ACTIVE", Map.of(
                "attachedVpcIds", List.of("vpc-001", "vpc-missing")
        ));
        CloudResource nat = resource("NAT_GATEWAY", "nat-001", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "subnetId", "subnet-001"
        ));
        CloudResource routeTable = resource("ROUTE_TABLE", "rtb-001", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "associatedSubnetIds", List.of("subnet-001", "subnet-missing"),
                "routes", List.of(
                        Map.of("destinationCidrBlock", "10.0.0.0/16", "gatewayId", "local"),
                        Map.of("destinationCidrBlock", "0.0.0.0/0", "gatewayId", "igw-001"),
                        Map.of("destinationCidrBlock", "10.1.0.0/16", "natGatewayId", "nat-001"),
                        Map.of("destinationCidrBlock", "172.16.0.0/16", "transitGatewayId", "tgw-unsupported")
                )
        ));

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of());

        reconciler.reconcileForConnection(
                orgId, connectionId, List.of(vpc, subnet, sg1, sg2, ec2, eni, igw, nat, routeTable));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CloudResourceRelationship>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(relationshipRepository).saveAll(savedCaptor.capture());

        List<CloudResourceRelationship> saved = savedCaptor.getValue();
        // 1 (SUBNET->VPC) + 2 (SG->VPC) + 5 (ENI->EC2,SUBNET,VPC,2*SG) + 1 (IGW->VPC) + 2 (NAT->VPC,SUBNET) + 4 (RT->VPC,SUBNET,IGW,NAT) = 15
        assertEquals(15, saved.size());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_ATTACHED_TO_INSTANCE.equals(r.getRelationshipType())).count());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_ASSOCIATED_WITH_SUBNET.equals(r.getRelationshipType())).count());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC.equals(r.getRelationshipType())).count());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY.equals(r.getRelationshipType())).count());
        assertEquals(1, saved.stream().filter(r -> CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY.equals(r.getRelationshipType())).count());
    }

    @Test
    void reconcileForConnection_linksSecurityGroupToVpcAndRejectsMissingUnknownCrossConnectionAndDuplicates() {
        CloudResource vpc = resource("VPC", "vpc-001", "ACTIVE", Map.of());
        CloudResource otherConnVpc = resource("VPC", "vpc-other", "ACTIVE", Map.of());
        otherConnVpc.setCloudConnectionId(UUID.randomUUID());

        CloudResource sgValid = resource("SECURITY_GROUP", "sg-valid", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource sgMissingVpc = resource("SECURITY_GROUP", "sg-missing-vpc", "ACTIVE", Map.of());
        CloudResource sgUnknownVpc = resource("SECURITY_GROUP", "sg-unknown-vpc", "ACTIVE", Map.of("vpcId", "vpc-does-not-exist"));
        CloudResource sgOtherConnVpc = resource("SECURITY_GROUP", "sg-cross-conn", "ACTIVE", Map.of("vpcId", "vpc-other"));

        List<CloudResource> resources = List.of(vpc, otherConnVpc, sgValid, sgMissingVpc, sgUnknownVpc, sgOtherConnVpc);

        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of());

        reconciler.reconcileForConnection(orgId, connectionId, resources);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CloudResourceRelationship>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(relationshipRepository).saveAll(savedCaptor.capture());

        List<CloudResourceRelationship> saved = savedCaptor.getValue();
        assertEquals(1, saved.size());
        CloudResourceRelationship edge = saved.get(0);
        assertEquals(sgValid.getId(), edge.getSourceResourceId());
        assertEquals(vpc.getId(), edge.getTargetResourceId());
        assertEquals(CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC, edge.getRelationshipType());
        assertEquals(Map.of("vpcId", "vpc-001"), edge.getMetadata());

        // Repeated reconciliation with existing edge does not duplicate or re-save
        org.mockito.Mockito.reset(relationshipRepository);
        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of(edge));

        reconciler.reconcileForConnection(orgId, connectionId, resources);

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
