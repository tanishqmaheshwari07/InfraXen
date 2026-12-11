package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudResourceGraphResponse;
import com.infraxen.cloud.dto.CloudResourceRelationshipResponse;
import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudInventoryServiceImplTest {

    @Mock
    private CloudResourceRepository cloudResourceRepository;

    @Mock
    private CloudConnectionRepository cloudConnectionRepository;

    @Mock
    private CloudResourceRelationshipRepository cloudResourceRelationshipRepository;

    @Mock
    private OrganizationAuthorizationService authorizationService;

    @InjectMocks
    private CloudInventoryServiceImpl cloudInventoryService;

    private UUID userId;
    private UUID orgId;
    private UUID connectionId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
    }

    @Test
    void getOrganizationInventory_appliesFiltersLifecycleStatusAndLastSuccessfulSync() {
        CloudResource ec2 = buildResource("EC2_INSTANCE", "i-123", "ap-south-1");
        ec2.setLifecycleStatus("STALE");

        OffsetDateTime lastSync = OffsetDateTime.now().minusMinutes(5);
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setLastSuccessfulSyncAt(lastSync);

        Pageable expectedPageable = PageRequest.of(1, 10, Sort.by(Sort.Direction.ASC, "resourceName"));
        Page<CloudResource> pageResult = new PageImpl<>(List.of(ec2), expectedPageable, 25);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), eq("EC2_INSTANCE"), eq("ap-south-1"), eq(connectionId),
                eq("AWS"), eq("STALE"), eq(true), any(Pageable.class)))
                .thenReturn(pageResult);
        when(cloudConnectionRepository.findAllByOrganizationId(orgId))
                .thenReturn(List.of(conn));

        PagedResponse<CloudResourceResponse> response = cloudInventoryService.getOrganizationInventory(
                userId, orgId, "ec2_instance", "AP-SOUTH-1", connectionId, "aws",
                "stale", true, 1, 10, "resourceName", "asc"
        );

        assertEquals(1, response.content().size());
        assertEquals("STALE", response.content().get(0).lifecycleStatus());
        assertEquals(lastSync, response.content().get(0).lastSuccessfulSyncAt());
        assertNotNull(response.content().get(0).lastSeenAt());
        assertEquals(1, response.page());
        assertEquals(10, response.size());
        assertEquals(25, response.totalElements());
        assertEquals(3, response.totalPages());

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(cloudResourceRepository).findOrganizationInventory(
                eq(orgId), eq("EC2_INSTANCE"), eq("ap-south-1"), eq(connectionId),
                eq("AWS"), eq("STALE"), eq(true), pageableCaptor.capture());
        assertEquals(Sort.Direction.ASC, pageableCaptor.getValue().getSort().getOrderFor("resourceName").getDirection());
        verify(cloudResourceRepository, never()).findAll();
    }

    @Test
    void getOrganizationInventory_emptyInventory_returnsEmptyPagedResponse() {
        Pageable pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "discoveredAt"));
        Page<CloudResource> emptyPage = new PageImpl<>(List.of(), pageable, 0);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(emptyPage);
        when(cloudConnectionRepository.findAllByOrganizationId(orgId)).thenReturn(List.of());

        PagedResponse<CloudResourceResponse> response = cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, null, null,
                0, 20, "discoveredAt", "desc"
        );

        assertTrue(response.content().isEmpty());
        assertEquals(0, response.totalElements());
        assertEquals(0, response.totalPages());
        assertTrue(response.first());
        assertTrue(response.last());
    }

    @Test
    void getOrganizationInventory_rejectsNegativePageAndInvalidSizes() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        assertThrows(ResponseStatusException.class, () -> cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, null, null, -1, 20, "discoveredAt", "desc"));
        assertThrows(ResponseStatusException.class, () -> cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, null, null, 0, 0, "discoveredAt", "desc"));
        assertThrows(ResponseStatusException.class, () -> cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, null, null, 0, 101, "discoveredAt", "desc"));

        verifyNoInteractions(cloudResourceRepository);
    }

    @Test
    void getOrganizationInventory_rejectsInvalidLifecycleStatusSortByAndDirection() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        assertThrows(ResponseStatusException.class, () -> cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, "ARCHIVED", null, 0, 20, "discoveredAt", "desc"));
        assertThrows(ResponseStatusException.class, () -> cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, null, null, 0, 20, "passwordHash", "desc"));
        assertThrows(ResponseStatusException.class, () -> cloudInventoryService.getOrganizationInventory(
                userId, orgId, null, null, null, null, null, null, 0, 20, "discoveredAt", "sideways"));

        verifyNoInteractions(cloudResourceRepository);
    }

    @Test
    void getOrganizationInventory_nonMember_throwsForbidden() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this organization"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getOrganizationInventory(
                        userId, orgId, null, null, null, null, null, null,
                        0, 20, "discoveredAt", "desc")
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(cloudResourceRepository);
    }

    @Test
    void getResourceDetails_validOrgMember_returnsResourceWithLastSuccessfulSync() {
        UUID resourceId = UUID.randomUUID();
        CloudResource s3 = buildResource("S3_BUCKET", "infraxen-logs", "us-east-1");
        s3.setId(resourceId);

        OffsetDateTime lastSync = OffsetDateTime.now().minusMinutes(10);
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setLastSuccessfulSyncAt(lastSync);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudResourceRepository.findByIdAndOrganizationId(resourceId, orgId))
                .thenReturn(Optional.of(s3));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));

        CloudResourceResponse response =
                cloudInventoryService.getResourceDetails(userId, orgId, resourceId);

        assertEquals(resourceId, response.id());
        assertEquals("S3_BUCKET", response.resourceType());
        assertEquals(lastSync, response.lastSuccessfulSyncAt());
    }

    @Test
    void getResourceDetails_missingOrCrossOrgResource_throwsNotFound() {
        UUID foreignResourceId = UUID.randomUUID();

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudResourceRepository.findByIdAndOrganizationId(foreignResourceId, orgId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> cloudInventoryService.getResourceDetails(userId, orgId, foreignResourceId)
        );
    }

    @Test
    void getConnectionInventory_validMemberAndConnection_returnsPagedResources() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);

        CloudResource s3 = buildResource("S3_BUCKET", "bucket-1", "us-east-1");
        Page<CloudResource> page = new PageImpl<>(List.of(s3), PageRequest.of(0, 20), 1);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), eq(connectionId), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(page);
        when(cloudConnectionRepository.findAllByOrganizationId(orgId))
                .thenReturn(List.of(conn));

        PagedResponse<CloudResourceResponse> response = cloudInventoryService.getConnectionInventory(
                userId, orgId, connectionId, null, null, null, null, null, 0, 20, "discoveredAt", "desc");

        assertEquals(1, response.content().size());
        assertEquals("bucket-1", response.content().get(0).externalResourceId());
    }

    @Test
    void getConnectionInventory_missingOrCrossOrgConnection_throwsNotFound() {
        UUID foreignConnId = UUID.randomUUID();
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(foreignConnId, orgId))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getConnectionInventory(
                        userId, orgId, foreignConnId, null, null, null, null, null, 0, 20, "discoveredAt", "desc")
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verifyNoInteractions(cloudResourceRepository);
    }

    @Test
    void getResourceGraph_validConnection_returnsNodesAndEdges() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);

        CloudResource vpc = buildResource("VPC", "vpc-1", "us-east-1");
        CloudResource ec2 = buildResource("EC2_INSTANCE", "i-1", "us-east-1");
        CloudResourceRelationship edge = new CloudResourceRelationship();
        edge.setId(UUID.randomUUID());
        edge.setOrganizationId(orgId);
        edge.setCloudConnectionId(connectionId);
        edge.setSourceResourceId(ec2.getId());
        edge.setTargetResourceId(vpc.getId());
        edge.setRelationshipType("RUNS_IN_VPC");
        edge.setMetadata(Map.of("vpcId", "vpc-1"));

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), eq(connectionId), isNull(), eq("ACTIVE"), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(ec2, vpc), PageRequest.of(0, 500), 2));
        when(cloudResourceRelationshipRepository.findGraphEdges(eq(orgId), eq(connectionId), any()))
                .thenReturn(List.of(edge));

        CloudResourceGraphResponse graph = cloudInventoryService.getResourceGraph(
                userId, orgId, connectionId, null, 500);

        assertEquals(2, graph.nodeCount());
        assertEquals(1, graph.edgeCount());
        assertFalse(graph.truncated());
        assertEquals("ACTIVE", graph.lifecycleFilter());
        assertEquals(1, graph.countsByResourceType().get("EC2_INSTANCE"));
        assertEquals(1, graph.countsByResourceType().get("VPC"));
        assertEquals(2, graph.countsByLifecycleStatus().get("ACTIVE"));
        assertEquals(Map.of("key", "value"), graph.nodes().get(0).details());
        assertEquals("RUNS_IN_VPC", graph.edges().get(0).relationshipType());
    }

    @Test
    void getResourceGraph_emptyInventory_returnsEmptyGraphWithoutEdgeQuery() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), eq("ACTIVE"), isNull(), any(Pageable.class)))
                .thenReturn(Page.empty());

        CloudResourceGraphResponse graph = cloudInventoryService.getResourceGraph(
                userId, orgId, null, null, 500);

        assertEquals(0, graph.nodeCount());
        assertEquals(0, graph.edgeCount());
        assertEquals("ACTIVE", graph.lifecycleFilter());
        assertTrue(graph.countsByResourceType().isEmpty());
        assertTrue(graph.countsByLifecycleStatus().isEmpty());
        verifyNoInteractions(cloudResourceRelationshipRepository);
    }

    @Test
    void getResourceGraph_invalidLimitAndTruncatedFlag_handledCorrectly() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        ResponseStatusException low = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getResourceGraph(userId, orgId, null, null, 0)
        );
        assertEquals(HttpStatus.BAD_REQUEST, low.getStatusCode());

        ResponseStatusException high = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getResourceGraph(userId, orgId, null, null, 501)
        );
        assertEquals(HttpStatus.BAD_REQUEST, high.getStatusCode());

        CloudResource ec2 = buildResource("EC2_INSTANCE", "i-1", "us-east-1");
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), eq("ACTIVE"), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(ec2), PageRequest.of(0, 1), 2));
        when(cloudResourceRelationshipRepository.findGraphEdges(eq(orgId), isNull(), any()))
                .thenReturn(List.of());

        CloudResourceGraphResponse truncatedGraph = cloudInventoryService.getResourceGraph(
                userId, orgId, null, null, 1);
        assertTrue(truncatedGraph.truncated());
        assertEquals(1, truncatedGraph.nodeCount());
        assertEquals(1, truncatedGraph.countsByResourceType().get("EC2_INSTANCE"));
        assertEquals(1, truncatedGraph.countsByLifecycleStatus().get("ACTIVE"));
    }

    @Test
    void getResourceGraph_explicitLifecycleFilters_honorDeletedStaleAndActiveAndDropDanglingEdges() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        CloudResource deletedEc2 = buildResource("EC2_INSTANCE", "i-del", "us-east-1");
        deletedEc2.setLifecycleStatus("DELETED");
        CloudResource activeVpc = buildResource("VPC", "vpc-active", "us-east-1");
        CloudResourceRelationship danglingEdge = new CloudResourceRelationship();
        danglingEdge.setId(UUID.randomUUID());
        danglingEdge.setOrganizationId(orgId);
        danglingEdge.setCloudConnectionId(connectionId);
        danglingEdge.setSourceResourceId(deletedEc2.getId());
        danglingEdge.setTargetResourceId(activeVpc.getId());
        danglingEdge.setRelationshipType("RUNS_IN_VPC");

        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), eq("DELETED"), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(deletedEc2), PageRequest.of(0, 500), 1));
        when(cloudResourceRelationshipRepository.findGraphEdges(eq(orgId), isNull(), any()))
                .thenReturn(List.of(danglingEdge));

        CloudResourceGraphResponse deletedGraph = cloudInventoryService.getResourceGraph(
                userId, orgId, null, "deleted", 500);
        assertEquals(1, deletedGraph.nodeCount());
        assertEquals("DELETED", deletedGraph.lifecycleFilter());
        assertEquals("DELETED", deletedGraph.nodes().get(0).lifecycleStatus());
        assertEquals(1, deletedGraph.countsByLifecycleStatus().get("DELETED"));
        assertEquals(0, deletedGraph.edgeCount());

        CloudResource staleEbs = buildResource("EBS_VOLUME", "vol-stale", "us-east-1");
        staleEbs.setLifecycleStatus("STALE");
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), eq("STALE"), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(staleEbs), PageRequest.of(0, 500), 1));
        when(cloudResourceRelationshipRepository.findGraphEdges(eq(orgId), isNull(), any()))
                .thenReturn(List.of());

        CloudResourceGraphResponse staleGraph = cloudInventoryService.getResourceGraph(
                userId, orgId, null, "STALE", 500);
        assertEquals(1, staleGraph.nodeCount());
        assertEquals("STALE", staleGraph.nodes().get(0).lifecycleStatus());

        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), eq("ACTIVE"), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(activeVpc), PageRequest.of(0, 500), 1));

        CloudResourceGraphResponse activeGraph = cloudInventoryService.getResourceGraph(
                userId, orgId, null, "ACTIVE", 500);
        assertEquals(1, activeGraph.nodeCount());
        assertEquals("ACTIVE", activeGraph.nodes().get(0).lifecycleStatus());
    }

    @Test
    void getResourceGraph_crossOrganizationConnection_throwsNotFound() {
        UUID foreignConnectionId = UUID.randomUUID();
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(foreignConnectionId, orgId))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getResourceGraph(userId, orgId, foreignConnectionId, null, 500)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verifyNoInteractions(cloudResourceRepository, cloudResourceRelationshipRepository);
    }

    @Test
    void validateResourceGraph_healthyGraphWithStandaloneResources_returnsZeroFindingsAndIsReadOnly() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);

        CloudResource vpc = buildResource("VPC", "vpc-1", "us-east-1");
        CloudResource ec2 = buildResource("EC2_INSTANCE", "i-1", "us-east-1");
        CloudResource s3 = buildResource("S3_BUCKET", "my-bucket", "us-east-1");
        CloudResource unattachedEbs = buildResource("EBS_VOLUME", "vol-free", "us-east-1");
        unattachedEbs.setDetails(Map.of("attachedInstanceIds", List.of()));

        CloudResourceRelationship edge = new CloudResourceRelationship();
        edge.setId(UUID.randomUUID());
        edge.setOrganizationId(orgId);
        edge.setCloudConnectionId(connectionId);
        edge.setSourceResourceId(ec2.getId());
        edge.setTargetResourceId(vpc.getId());
        edge.setRelationshipType("RUNS_IN_VPC");

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), eq(connectionId), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(vpc, ec2, s3, unattachedEbs)));
        when(cloudResourceRelationshipRepository.findAllByOrganizationIdAndOptionalCloudConnectionId(orgId, connectionId))
                .thenReturn(List.of(edge));

        var result = cloudInventoryService.validateResourceGraph(userId, orgId, connectionId, null);

        assertEquals(4, result.totalNodesEvaluated());
        assertEquals(1, result.totalRelationshipsEvaluated());
        assertEquals(0, result.totalFindings());
        assertTrue(result.findings().isEmpty());
        verify(cloudResourceRepository, never()).save(any());
        verify(cloudResourceRelationshipRepository, never()).saveAll(any());
        verify(cloudResourceRelationshipRepository, never()).deleteAll(any());
    }

    @Test
    void validateResourceGraph_detectsOrphanDanglingDuplicateInvalidAndInactiveFindings() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        CloudResource vpc = buildResource("VPC", "vpc-1", "us-east-1");
        CloudResource orphanEc2 = buildResource("EC2_INSTANCE", "i-orphan", "us-east-1");
        CloudResource staleSubnet = buildResource("SUBNET", "subnet-stale", "us-east-1");
        staleSubnet.setLifecycleStatus("STALE");
        CloudResource s3 = buildResource("S3_BUCKET", "bucket-1", "us-east-1");

        // 1. Inactive endpoint + duplicate edge
        CloudResourceRelationship staleEdge1 = new CloudResourceRelationship();
        staleEdge1.setId(UUID.randomUUID());
        staleEdge1.setOrganizationId(orgId);
        staleEdge1.setCloudConnectionId(connectionId);
        staleEdge1.setSourceResourceId(staleSubnet.getId());
        staleEdge1.setTargetResourceId(vpc.getId());
        staleEdge1.setRelationshipType("BELONGS_TO_VPC");

        CloudResourceRelationship staleEdge2 = new CloudResourceRelationship();
        staleEdge2.setId(UUID.randomUUID());
        staleEdge2.setOrganizationId(orgId);
        staleEdge2.setCloudConnectionId(connectionId);
        staleEdge2.setSourceResourceId(staleSubnet.getId());
        staleEdge2.setTargetResourceId(vpc.getId());
        staleEdge2.setRelationshipType("BELONGS_TO_VPC");

        // 2. Dangling edge
        CloudResourceRelationship danglingEdge = new CloudResourceRelationship();
        danglingEdge.setId(UUID.randomUUID());
        danglingEdge.setOrganizationId(orgId);
        danglingEdge.setCloudConnectionId(connectionId);
        danglingEdge.setSourceResourceId(UUID.randomUUID());
        danglingEdge.setTargetResourceId(vpc.getId());
        danglingEdge.setRelationshipType("RUNS_IN_VPC");

        // 3. Invalid relationship type (S3_BUCKET -> VPC via RUNS_IN_VPC)
        CloudResourceRelationship invalidEdge = new CloudResourceRelationship();
        invalidEdge.setId(UUID.randomUUID());
        invalidEdge.setOrganizationId(orgId);
        invalidEdge.setCloudConnectionId(connectionId);
        invalidEdge.setSourceResourceId(s3.getId());
        invalidEdge.setTargetResourceId(vpc.getId());
        invalidEdge.setRelationshipType("RUNS_IN_VPC");

        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(vpc, orphanEc2, staleSubnet, s3)));
        when(cloudResourceRelationshipRepository.findAllByOrganizationIdAndOptionalCloudConnectionId(orgId, null))
                .thenReturn(List.of(staleEdge1, staleEdge2, danglingEdge, invalidEdge));

        var result = cloudInventoryService.validateResourceGraph(userId, orgId, null, null);

        assertEquals(3, result.totalNodesEvaluated()); // ACTIVE only: vpc, orphanEc2, s3
        assertEquals(4, result.totalRelationshipsEvaluated());
        assertEquals(6, result.totalFindings()); // 2 INACTIVE_ENDPOINT + 1 DUPLICATE + 1 DANGLING + 1 INVALID + 1 ORPHAN
        assertEquals(1, result.countsByFindingType().get("DUPLICATE_RELATIONSHIP"));
        assertEquals(1, result.countsByFindingType().get("DANGLING_RELATIONSHIP"));
        assertEquals(1, result.countsByFindingType().get("INVALID_RELATIONSHIP_TYPE"));
        assertEquals(2, result.countsByFindingType().get("INACTIVE_ENDPOINT"));
        assertEquals(1, result.countsByFindingType().get("ORPHAN_RESOURCE"));
        assertEquals(3, result.countsBySeverity().get("ERROR"));
        assertEquals(3, result.countsBySeverity().get("WARNING"));
    }

    @Test
    void validateResourceGraph_emptyInventoryAndCrossOrgConnection_handledCorrectly() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudResourceRepository.findOrganizationInventory(
                eq(orgId), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(Page.empty());
        when(cloudResourceRelationshipRepository.findAllByOrganizationIdAndOptionalCloudConnectionId(orgId, null))
                .thenReturn(List.of());

        var emptyResult = cloudInventoryService.validateResourceGraph(userId, orgId, null, null);
        assertEquals(0, emptyResult.totalNodesEvaluated());
        assertEquals(0, emptyResult.totalRelationshipsEvaluated());
        assertEquals(0, emptyResult.totalFindings());
        assertTrue(emptyResult.findings().isEmpty());

        UUID foreignConnectionId = UUID.randomUUID();
        when(cloudConnectionRepository.findByIdAndOrganizationId(foreignConnectionId, orgId))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.validateResourceGraph(userId, orgId, foreignConnectionId, null)
        );
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void getOrganizationRelationships_returnsPagedDtosAndEnforcesConnectionOwnership() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        CloudConnection connection = new CloudConnection();
        connection.setId(connectionId);
        connection.setOrganizationId(orgId);
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(connection));

        CloudResourceRelationship rel = new CloudResourceRelationship();
        rel.setId(UUID.randomUUID());
        rel.setOrganizationId(orgId);
        rel.setCloudConnectionId(connectionId);
        rel.setSourceResourceId(UUID.randomUUID());
        rel.setTargetResourceId(UUID.randomUUID());
        rel.setRelationshipType("RUNS_IN_VPC");
        rel.setMetadata(Map.of("vpcId", "vpc-123"));
        rel.setCreatedAt(OffsetDateTime.now());
        rel.setUpdatedAt(OffsetDateTime.now());

        when(cloudResourceRelationshipRepository.findOrganizationRelationships(
                eq(orgId),
                eq(connectionId),
                eq("RUNS_IN_VPC"),
                isNull(),
                isNull(),
                any(Pageable.class)
        )).thenReturn(new PageImpl<>(List.of(rel), PageRequest.of(0, 20), 1));

        PagedResponse<CloudResourceRelationshipResponse> response =
                cloudInventoryService.getOrganizationRelationships(
                        userId, orgId, connectionId, "runs_in_vpc", null, null, 0, 20, "createdAt", "desc");

        assertEquals(1, response.content().size());
        assertEquals("RUNS_IN_VPC", response.content().get(0).relationshipType());
        assertEquals(connectionId, response.content().get(0).cloudConnectionId());

        UUID foreignConnectionId = UUID.randomUUID();
        when(cloudConnectionRepository.findByIdAndOrganizationId(foreignConnectionId, orgId))
                .thenReturn(Optional.empty());
        ResponseStatusException notFoundEx = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getOrganizationRelationships(
                        userId, orgId, foreignConnectionId, null, null, null, 0, 20, "createdAt", "desc")
        );
        assertEquals(HttpStatus.NOT_FOUND, notFoundEx.getStatusCode());
    }

    @Test
    void getResourceRelationships_returnsPagedDtosAndRejectsCrossOrgOrInvalidDirection() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));

        CloudResource resource = buildResource("EC2_INSTANCE", "i-123", "ap-south-1");
        when(cloudResourceRepository.findByIdAndOrganizationId(resource.getId(), orgId))
                .thenReturn(Optional.of(resource));

        CloudResourceRelationship rel = new CloudResourceRelationship();
        rel.setId(UUID.randomUUID());
        rel.setOrganizationId(orgId);
        rel.setCloudConnectionId(connectionId);
        rel.setSourceResourceId(resource.getId());
        rel.setTargetResourceId(UUID.randomUUID());
        rel.setRelationshipType("LOCATED_IN_SUBNET");
        rel.setMetadata(Map.of("subnetId", "subnet-123"));
        rel.setCreatedAt(OffsetDateTime.now());
        rel.setUpdatedAt(OffsetDateTime.now());

        when(cloudResourceRelationshipRepository.findResourceRelationships(
                eq(orgId),
                eq(resource.getId()),
                isNull(),
                eq("OUTGOING"),
                any(Pageable.class)
        )).thenReturn(new PageImpl<>(List.of(rel), PageRequest.of(0, 20), 1));

        PagedResponse<CloudResourceRelationshipResponse> response =
                cloudInventoryService.getResourceRelationships(
                        userId, orgId, resource.getId(), null, "outgoing", 0, 20, "createdAt", "desc");

        assertEquals(1, response.content().size());
        assertEquals(resource.getId(), response.content().get(0).sourceResourceId());

        ResponseStatusException badDirEx = assertThrows(
                ResponseStatusException.class,
                () -> cloudInventoryService.getResourceRelationships(
                        userId, orgId, resource.getId(), null, "SIDEWAYS", 0, 20, "createdAt", "desc")
        );
        assertEquals(HttpStatus.BAD_REQUEST, badDirEx.getStatusCode());

        UUID foreignResourceId = UUID.randomUUID();
        when(cloudResourceRepository.findByIdAndOrganizationId(foreignResourceId, orgId))
                .thenReturn(Optional.empty());
        assertThrows(
                ResourceNotFoundException.class,
                () -> cloudInventoryService.getResourceRelationships(
                        userId, orgId, foreignResourceId, null, "ALL", 0, 20, "createdAt", "desc")
        );
    }

    private CloudResource buildResource(String type, String externalId, String region) {
        CloudResource resource = new CloudResource();
        resource.setId(UUID.randomUUID());
        resource.setCloudConnectionId(connectionId);
        resource.setProvider("AWS");
        resource.setResourceType(type);
        resource.setExternalResourceId(externalId);
        resource.setResourceName(externalId);
        resource.setRegion(region);
        resource.setStatus("ACTIVE");
        resource.setLifecycleStatus("ACTIVE");
        resource.setDetails(Map.of("key", "value"));
        resource.setDiscoveredAt(OffsetDateTime.now());
        resource.setLastSeenAt(OffsetDateTime.now());
        resource.setCreatedAt(OffsetDateTime.now());
        resource.setUpdatedAt(OffsetDateTime.now());
        return resource;
    }
}
