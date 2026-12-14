package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.service.CloudRiskScoringService;
import com.infraxen.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/risk-score")
@RequiredArgsConstructor
public class CloudRiskController {

    private final CloudRiskScoringService cloudRiskScoringService;

    @GetMapping
    public CloudRiskScoreResponse getRiskScore(
            @AuthenticationPrincipal User authenticatedUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID cloudConnectionId) {

        if (authenticatedUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required"
            );
        }

        return cloudRiskScoringService.getRiskScore(
                authenticatedUser.getId(),
                organizationId,
                cloudConnectionId
        );
    }
}
