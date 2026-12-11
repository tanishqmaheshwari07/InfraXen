package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeterministicFindingsEngine {

    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final List<FindingRule> rules;

    @Transactional(readOnly = true)
    public List<EvaluatedFinding> analyzeConnection(UUID organizationId, UUID cloudConnectionId) {
        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        List<CloudResource> resources =
                cloudResourceRepository.findAllByCloudConnectionId(connection.getId());
        List<CloudResourceRelationship> relationships =
                cloudResourceRelationshipRepository.findAllByOrganizationIdAndCloudConnectionId(
                        organizationId,
                        connection.getId()
                );

        FindingEvaluationContext context = new FindingEvaluationContext(
                connection,
                resources,
                relationships,
                OffsetDateTime.now()
        );
        return evaluateContext(context);
    }

    public List<EvaluatedFinding> evaluateContext(FindingEvaluationContext context) {
        if (context == null || context.getConnection() == null || rules == null || rules.isEmpty()) {
            return List.of();
        }

        List<FindingRule> orderedRules = rules.stream()
                .sorted(Comparator.comparing(FindingRule::ruleId))
                .toList();

        List<EvaluatedFinding> findings = new ArrayList<>();
        for (FindingRule rule : orderedRules) {
            List<EvaluatedFinding> ruleFindings = rule.evaluate(context);
            if (ruleFindings != null && !ruleFindings.isEmpty()) {
                findings.addAll(ruleFindings);
            }
        }
        return Collections.unmodifiableList(findings);
    }
}
