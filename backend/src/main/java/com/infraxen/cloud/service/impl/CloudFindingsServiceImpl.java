package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudFindingResponse;
import com.infraxen.cloud.dto.CloudFindingSummaryResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.remediation.ChangeImpactAnalyzer;
import com.infraxen.cloud.remediation.RemediationPlanBuilder;
import com.infraxen.cloud.remediation.RemediationRecommendationCatalog;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.service.CloudFindingsService;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class CloudFindingsServiceImpl implements CloudFindingsService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_FILTER_LENGTH = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "lastDetectedAt",
            "firstDetectedAt",
            "lastEvaluatedAt",
            "severity",
            "status",
            "createdAt",
            "updatedAt"
    );

    private final CloudFindingRepository cloudFindingRepository;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final RemediationRecommendationCatalog remediationRecommendationCatalog;
    private final RemediationPlanBuilder remediationPlanBuilder;
    private final ChangeImpactAnalyzer changeImpactAnalyzer;

    public CloudFindingsServiceImpl(
            CloudFindingRepository cloudFindingRepository,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            OrganizationAuthorizationService authorizationService) {
        this(
                cloudFindingRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                null,
                authorizationService,
                new RemediationRecommendationCatalog(),
                new RemediationPlanBuilder(),
                new ChangeImpactAnalyzer()
        );
    }

    public CloudFindingsServiceImpl(
            CloudFindingRepository cloudFindingRepository,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            OrganizationAuthorizationService authorizationService,
            RemediationRecommendationCatalog remediationRecommendationCatalog) {
        this(
                cloudFindingRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                null,
                authorizationService,
                remediationRecommendationCatalog,
                new RemediationPlanBuilder(),
                new ChangeImpactAnalyzer()
        );
    }

    public CloudFindingsServiceImpl(
            CloudFindingRepository cloudFindingRepository,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            OrganizationAuthorizationService authorizationService,
            RemediationRecommendationCatalog remediationRecommendationCatalog,
            RemediationPlanBuilder remediationPlanBuilder) {
        this(
                cloudFindingRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                null,
                authorizationService,
                remediationRecommendationCatalog,
                remediationPlanBuilder,
                new ChangeImpactAnalyzer()
        );
    }

    @Autowired
    public CloudFindingsServiceImpl(
            CloudFindingRepository cloudFindingRepository,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            OrganizationAuthorizationService authorizationService,
            RemediationRecommendationCatalog remediationRecommendationCatalog,
            RemediationPlanBuilder remediationPlanBuilder,
            ChangeImpactAnalyzer changeImpactAnalyzer) {
        this.cloudFindingRepository = cloudFindingRepository;
        this.cloudConnectionRepository = cloudConnectionRepository;
        this.cloudResourceRepository = cloudResourceRepository;
        this.cloudResourceRelationshipRepository = cloudResourceRelationshipRepository;
        this.authorizationService = authorizationService;
        this.remediationRecommendationCatalog = remediationRecommendationCatalog != null
                ? remediationRecommendationCatalog
                : new RemediationRecommendationCatalog();
        this.remediationPlanBuilder = remediationPlanBuilder != null
                ? remediationPlanBuilder
                : new RemediationPlanBuilder();
        this.changeImpactAnalyzer = changeImpactAnalyzer != null
                ? changeImpactAnalyzer
                : new ChangeImpactAnalyzer();
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<CloudFindingResponse> getFindings(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID resourceId,
            String severity,
            String status,
            String findingType,
            String ruleId,
            int page,
            int size,
            String sortBy,
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        if (cloudConnectionId != null) {
            cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
        }

        if (resourceId != null) {
            cloudResourceRepository
                    .findByIdAndOrganizationId(resourceId, organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Cloud resource not found"));
        }

        Pageable pageable = buildPageable(page, size, sortBy, direction);
        CloudFindingSeverity normalizedSeverity = parseSeverity(severity);
        CloudFindingStatus normalizedStatus = parseStatus(status, false);
        String normalizedFindingType = normalizeIdentifierFilter(findingType, "findingType");
        String normalizedRuleId = normalizeIdentifierFilter(ruleId, "ruleId");

        Page<CloudFinding> resultPage = cloudFindingRepository.findOrganizationFindings(
                organizationId,
                cloudConnectionId,
                resourceId,
                normalizedStatus,
                normalizedSeverity,
                normalizedFindingType,
                normalizedRuleId,
                pageable
        );

        return PagedResponse.fromPage(resultPage, CloudFindingResponse::fromEntity);
    }

    @Override
    @Transactional(readOnly = true)
    public CloudFindingResponse getFindingDetails(
            UUID userId,
            UUID organizationId,
            UUID findingId) {

        authorizationService.requireMembership(userId, organizationId);

        CloudFinding finding = cloudFindingRepository
                .findByIdAndOrganizationId(findingId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud finding not found"));

        return CloudFindingResponse.fromEntity(finding);
    }

    @Override
    @Transactional(readOnly = true)
    public RemediationRecommendationResponse getFindingRemediation(
            UUID userId,
            UUID organizationId,
            UUID findingId) {

        authorizationService.requireMembership(userId, organizationId);

        CloudFinding finding = cloudFindingRepository
                .findByIdAndOrganizationId(findingId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud finding not found"));

        return remediationRecommendationCatalog.recommend(finding);
    }

    @Override
    @Transactional(readOnly = true)
    public RemediationPlanResponse getFindingRemediationPlan(
            UUID userId,
            UUID organizationId,
            UUID findingId) {

        authorizationService.requireMembership(userId, organizationId);

        CloudFinding finding = cloudFindingRepository
                .findByIdAndOrganizationId(findingId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud finding not found"));

        RemediationRecommendationResponse recommendation =
                remediationRecommendationCatalog.recommend(finding);
        return remediationPlanBuilder.buildPlan(finding, recommendation);
    }

    @Override
    @Transactional(readOnly = true)
    public RemediationImpactResponse getFindingRemediationImpact(
            UUID userId,
            UUID organizationId,
            UUID findingId,
            int maxDepth) {

        authorizationService.requireMembership(userId, organizationId);

        CloudFinding finding = cloudFindingRepository
                .findByIdAndOrganizationId(findingId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud finding not found"));

        CloudResource targetResource = null;
        List<CloudResource> connectionResources = List.of();
        List<CloudResourceRelationship> connectionRelationships = List.of();

        if (finding.getResourceId() != null) {
            targetResource = cloudResourceRepository
                    .findByIdAndOrganizationId(finding.getResourceId(), organizationId)
                    .orElse(null);

            if (targetResource != null) {
                connectionResources = cloudResourceRepository
                        .findAllByCloudConnectionId(finding.getCloudConnectionId());
                if (cloudResourceRelationshipRepository != null) {
                    connectionRelationships = cloudResourceRelationshipRepository
                            .findAllByOrganizationIdAndCloudConnectionId(
                                    organizationId,
                                    finding.getCloudConnectionId()
                            );
                }
            }
        }

        return changeImpactAnalyzer.analyze(
                finding,
                targetResource,
                connectionResources,
                connectionRelationships,
                maxDepth,
                OffsetDateTime.now()
        );
    }

    @Override
    @Transactional
    public CloudFindingResponse updateFindingStatus(
            UUID userId,
            UUID organizationId,
            UUID findingId,
            String targetStatusRaw) {

        authorizationService.requireRole(userId, organizationId, OrganizationRole.ADMIN);

        CloudFindingStatus targetStatus = parseStatus(targetStatusRaw, true);

        CloudFinding finding = cloudFindingRepository
                .findByIdAndOrganizationId(findingId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud finding not found"));

        CloudFindingStatus currentStatus = finding.getStatus();
        validateTransition(currentStatus, targetStatus);

        if (currentStatus != targetStatus) {
            finding.setStatus(targetStatus);
            if (targetStatus == CloudFindingStatus.RESOLVED) {
                finding.setResolvedAt(OffsetDateTime.now());
            } else {
                finding.setResolvedAt(null);
            }
            finding = cloudFindingRepository.save(finding);
        }

        return CloudFindingResponse.fromEntity(finding);
    }

    @Override
    @Transactional(readOnly = true)
    public CloudFindingSummaryResponse getFindingsSummary(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        authorizationService.requireMembership(userId, organizationId);

        if (cloudConnectionId != null) {
            cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
        }

        Map<String, Long> countsByStatus = new LinkedHashMap<>();
        for (CloudFindingStatus s : CloudFindingStatus.values()) {
            countsByStatus.put(s.name(), 0L);
        }

        long total = 0L;
        List<Object[]> statusRows =
                cloudFindingRepository.countGroupedByStatus(organizationId, cloudConnectionId);
        for (Object[] row : statusRows) {
            if (row == null || row.length < 2 || row[0] == null || row[1] == null) {
                continue;
            }
            String key = row[0].toString();
            long count = ((Number) row[1]).longValue();
            countsByStatus.put(key, count);
            total += count;
        }

        Map<String, Long> countsBySeverity = new LinkedHashMap<>();
        for (CloudFindingSeverity sev : CloudFindingSeverity.values()) {
            countsBySeverity.put(sev.name(), 0L);
        }

        List<Object[]> severityRows =
                cloudFindingRepository.countGroupedBySeverity(organizationId, cloudConnectionId);
        for (Object[] row : severityRows) {
            if (row == null || row.length < 2 || row[0] == null || row[1] == null) {
                continue;
            }
            String key = row[0].toString();
            long count = ((Number) row[1]).longValue();
            countsBySeverity.put(key, count);
        }

        return new CloudFindingSummaryResponse(
                organizationId,
                cloudConnectionId,
                total,
                countsByStatus,
                countsBySeverity
        );
    }

    private void validateTransition(CloudFindingStatus current, CloudFindingStatus target) {
        if (current == target) {
            return;
        }
        if (current == CloudFindingStatus.RESOLVED && target == CloudFindingStatus.ACKNOWLEDGED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Cannot transition a RESOLVED finding directly to ACKNOWLEDGED; reopen to OPEN first"
            );
        }
    }

    private Pageable buildPageable(int page, int size, String sortBy, String direction) {
        if (page < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page index must be zero or greater"
            );
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page size must be between 1 and " + MAX_PAGE_SIZE
            );
        }

        String validatedSortBy = (sortBy == null || sortBy.isBlank()) ? "lastDetectedAt" : sortBy.trim();
        if (!ALLOWED_SORT_FIELDS.contains(validatedSortBy)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sortBy field");
        }

        Sort.Direction sortDirection;
        if (direction == null || direction.isBlank() || "desc".equalsIgnoreCase(direction.trim())) {
            sortDirection = Sort.Direction.DESC;
        } else if ("asc".equalsIgnoreCase(direction.trim())) {
            sortDirection = Sort.Direction.ASC;
        } else {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid sort direction; must be 'asc' or 'desc'"
            );
        }

        return PageRequest.of(page, size, Sort.by(sortDirection, validatedSortBy));
    }

    private CloudFindingSeverity parseSeverity(String severity) {
        if (severity == null || severity.isBlank()) {
            return null;
        }
        try {
            return CloudFindingSeverity.valueOf(severity.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid severity filter");
        }
    }

    private CloudFindingStatus parseStatus(String status, boolean required) {
        if (status == null || status.isBlank()) {
            if (required) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Finding status is required");
            }
            return null;
        }
        try {
            return CloudFindingStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid finding status");
        }
    }

    private String normalizeIdentifierFilter(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() > MAX_FILTER_LENGTH || !trimmed.matches("^[A-Z0-9_]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + fieldName + " filter");
        }
        return trimmed;
    }
}
