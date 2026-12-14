package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudFindingResponse;
import com.infraxen.cloud.dto.CloudFindingSummaryResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.dto.UpdateCloudFindingStatusRequest;
import com.infraxen.cloud.service.CloudFindingsService;
import com.infraxen.user.entity.User;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/findings")
@RequiredArgsConstructor
public class CloudFindingsController {

    private final CloudFindingsService cloudFindingsService;

    @GetMapping
    public PagedResponse<CloudFindingResponse> getFindings(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId,
            @RequestParam(required = false) UUID resourceId,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String findingType,
            @RequestParam(required = false) String ruleId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "lastDetectedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction) {

        return cloudFindingsService.getFindings(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId,
                resourceId,
                severity,
                status,
                findingType,
                ruleId,
                page,
                size,
                sortBy,
                direction
        );
    }

    @GetMapping("/summary")
    public CloudFindingSummaryResponse getFindingsSummary(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId) {

        return cloudFindingsService.getFindingsSummary(
                requireUserId(authenticatedUser),
                organizationId,
                cloudConnectionId
        );
    }

    @GetMapping("/{findingId}")
    public CloudFindingResponse getFindingDetails(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID findingId) {

        return cloudFindingsService.getFindingDetails(
                requireUserId(authenticatedUser),
                organizationId,
                findingId
        );
    }

    @GetMapping("/{findingId}/remediation")
    public RemediationRecommendationResponse getFindingRemediation(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID findingId) {

        return cloudFindingsService.getFindingRemediation(
                requireUserId(authenticatedUser),
                organizationId,
                findingId
        );
    }

    @GetMapping("/{findingId}/remediation-plan")
    public RemediationPlanResponse getFindingRemediationPlan(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID findingId) {

        return cloudFindingsService.getFindingRemediationPlan(
                requireUserId(authenticatedUser),
                organizationId,
                findingId
        );
    }

    @GetMapping("/{findingId}/remediation-impact")
    public RemediationImpactResponse getFindingRemediationImpact(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID findingId,
            @RequestParam(defaultValue = "2") int maxDepth) {

        return cloudFindingsService.getFindingRemediationImpact(
                requireUserId(authenticatedUser),
                organizationId,
                findingId,
                maxDepth
        );
    }

    @PatchMapping("/{findingId}/status")
    public CloudFindingResponse updateFindingStatus(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID findingId,
            @Valid @RequestBody UpdateCloudFindingStatusRequest request) {

        return cloudFindingsService.updateFindingStatus(
                requireUserId(authenticatedUser),
                organizationId,
                findingId,
                request.status()
        );
    }

    private UUID requireUserId(User authenticatedUser) {
        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }
        return authenticatedUser.getId();
    }
}
