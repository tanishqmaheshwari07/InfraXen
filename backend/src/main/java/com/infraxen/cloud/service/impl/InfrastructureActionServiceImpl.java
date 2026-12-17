package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionDescriptor;
import com.infraxen.cloud.actions.InfrastructureActionDryRunEngine;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.service.InfrastructureActionService;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InfrastructureActionServiceImpl implements InfrastructureActionService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureActionServiceImpl.class);

    private final OrganizationAuthorizationService authorizationService;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final InfrastructureActionRegistry actionRegistry;
    private final InfrastructureActionDryRunEngine dryRunEngine;

    @Override
    @Transactional(readOnly = true)
    public InfrastructureActionPlanResponse dryRunAction(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            InfrastructureActionDryRunRequest request) {

        authorizationService.requireMembership(userId, organizationId);

        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dry-run request is required");
        }

        InfrastructureActionDescriptor descriptor = actionRegistry
                .findDescriptor(request.actionType())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Unsupported infrastructure action type: " + request.actionType()
                ));

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud connection not found"));

        CloudResource targetResource = cloudResourceRepository
                .findByIdAndCloudConnectionId(request.targetResourceId(), cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud resource not found in connection"));

        List<CloudResource> connectionResources = cloudResourceRepository
                .findAllByCloudConnectionId(cloudConnectionId);
        if (connectionResources == null) {
            connectionResources = List.of();
        }
        List<CloudResourceRelationship> connectionRelationships = List.of();
        if (cloudResourceRelationshipRepository != null) {
            List<CloudResourceRelationship> loaded = cloudResourceRelationshipRepository
                    .findAllByOrganizationIdAndCloudConnectionId(organizationId, cloudConnectionId);
            if (loaded != null) {
                connectionRelationships = loaded;
            }
        }

        InfrastructureActionPlanResponse plan = dryRunEngine.buildDryRunPlan(
                organizationId,
                connection,
                targetResource,
                descriptor,
                request,
                connectionResources,
                connectionRelationships,
                OffsetDateTime.now()
        );

        log.info(
                "Infrastructure dry-run plan generated organizationId={} connectionId={} resourceId={} actionType={} status={}",
                organizationId,
                cloudConnectionId,
                targetResource.getId(),
                descriptor.actionType(),
                plan.status()
        );

        return plan;
    }
}
