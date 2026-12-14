package com.infraxen.cloud.risk;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.ConnectionRiskSummary;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskCategoryBreakdown;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskDriverItem;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskSeverityBreakdown;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Deterministic, explainable risk scoring policy over persisted {@link CloudFinding} records.
 *
 * <p>Scoring calibration:
 * <ul>
 *   <li>Severity base weights: CRITICAL=70, HIGH=35, MEDIUM=15, LOW=5, INFO=1.</li>
 *   <li>Status weights: OPEN=1.0, ACKNOWLEDGED=0.5, RESOLVED=0.0.</li>
 *   <li>Per-resource dampening: highest-impact active finding on a resource counts 1.0x; additional
 *       findings on the same (connectionId, resourceId) count 0.35x to prevent blind double-counting.</li>
 *   <li>Minor-noise ceiling: combined LOW + INFO effective points are capped at 30.0 prior to
 *       asymptotic normalization ({@code 100 * W / (W + 50)}).</li>
 *   <li>Risk levels: 0-19 LOW, 20-44 MODERATE, 45-69 HIGH, 70-100 CRITICAL.</li>
 * </ul>
 */
@Component
public class RiskScoringPolicy {

    public static final double OPEN_STATUS_WEIGHT = 1.0;
    public static final double ACKNOWLEDGED_STATUS_WEIGHT = 0.5;
    public static final double SECONDARY_RESOURCE_DAMPENING = 0.35;
    public static final double LOW_INFO_POINTS_CAP = 30.0;
    public static final double NORMALIZATION_K = 50.0;
    public static final int MAX_TOP_DRIVERS = 5;

    private static final List<CloudFindingSeverity> SEVERITY_DISPLAY_ORDER = List.of(
            CloudFindingSeverity.CRITICAL,
            CloudFindingSeverity.HIGH,
            CloudFindingSeverity.MEDIUM,
            CloudFindingSeverity.LOW,
            CloudFindingSeverity.INFO
    );

    private static final Map<CloudFindingSeverity, Double> SEVERITY_WEIGHTS = Map.of(
            CloudFindingSeverity.CRITICAL, 70.0,
            CloudFindingSeverity.HIGH, 35.0,
            CloudFindingSeverity.MEDIUM, 15.0,
            CloudFindingSeverity.LOW, 5.0,
            CloudFindingSeverity.INFO, 1.0
    );

    private static final Map<String, Double> RULE_MULTIPLIERS = Map.ofEntries(
            Map.entry("EBS_POTENTIALLY_UNATTACHED", 1.0),
            Map.entry("RESOURCE_MISSING_VPC_RELATIONSHIP", 1.0),
            Map.entry("RESOURCE_MISSING_SUBNET_RELATIONSHIP", 1.0),
            Map.entry("ENI_POTENTIALLY_UNUSED", 0.9),
            Map.entry("INVENTORY_POTENTIALLY_STALE", 0.6),
            Map.entry("RESOURCE_POTENTIALLY_STALE", 0.6),
            Map.entry("EC2_PUBLIC_EXPOSURE_PATH", 1.0),
            Map.entry("EC2_PUBLIC_IP_WITHOUT_IGW_PATH", 0.7),
            Map.entry("SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE", 0.85),
            Map.entry("NAT_GATEWAY_POTENTIALLY_UNUSED", 0.9),
            Map.entry("EC2_UNENCRYPTED_ATTACHED_EBS", 0.95)
    );

    public CloudRiskScoreResponse evaluate(
            UUID organizationId,
            UUID cloudConnectionId,
            List<CloudFinding> findings,
            long resolvedFindingCount,
            Map<UUID, String> connectionNamesById,
            OffsetDateTime evaluatedAt) {

        List<CloudFinding> activeFindings = (findings == null ? List.<CloudFinding>of() : findings)
                .stream()
                .filter(f -> f != null && f.getStatus() != CloudFindingStatus.RESOLVED)
                .toList();

        ScoreComputation orgScore = computeScore(activeFindings);

        List<ConnectionRiskSummary> connectionBreakdown = buildConnectionBreakdown(
                activeFindings,
                connectionNamesById == null ? Map.of() : connectionNamesById
        );

        return new CloudRiskScoreResponse(
                organizationId,
                cloudConnectionId,
                orgScore.score(),
                orgScore.riskLevel(),
                evaluatedAt != null ? evaluatedAt : OffsetDateTime.now(),
                round2(orgScore.rawWeightedPoints()),
                round2(orgScore.totalWeightedPoints()),
                orgScore.activeCount(),
                orgScore.openCount(),
                orgScore.acknowledgedCount(),
                Math.max(0L, resolvedFindingCount),
                orgScore.breakdownBySeverity(),
                orgScore.breakdownByFindingType(),
                orgScore.topDrivers(),
                connectionBreakdown
        );
    }

    private ScoreComputation computeScore(List<CloudFinding> activeFindings) {
        Map<ResourceScopeKey, List<CloudFinding>> resourceGroups = new LinkedHashMap<>();
        List<CloudFinding> connectionScoped = new ArrayList<>();

        for (CloudFinding finding : activeFindings) {
            if (finding.getResourceId() != null) {
                ResourceScopeKey key = new ResourceScopeKey(
                        finding.getCloudConnectionId(),
                        finding.getResourceId()
                );
                resourceGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(finding);
            } else {
                connectionScoped.add(finding);
            }
        }

        List<ScoredFinding> scoredFindings = new ArrayList<>(activeFindings.size());
        for (CloudFinding finding : connectionScoped) {
            double raw = rawPoints(finding);
            scoredFindings.add(new ScoredFinding(finding, raw, raw));
        }

        for (List<CloudFinding> group : resourceGroups.values()) {
            List<CloudFinding> sortedGroup = group.stream()
                    .sorted(Comparator
                            .comparingDouble(this::rawPoints).reversed()
                            .thenComparing(f -> severityRank(f.getSeverity()), Comparator.reverseOrder())
                            .thenComparing(f -> safeStr(f.getRuleId()))
                            .thenComparing(f -> f.getId() != null ? f.getId().toString() : ""))
                    .toList();

            for (int i = 0; i < sortedGroup.size(); i++) {
                CloudFinding finding = sortedGroup.get(i);
                double raw = rawPoints(finding);
                double factor = (i == 0) ? 1.0 : SECONDARY_RESOURCE_DAMPENING;
                scoredFindings.add(new ScoredFinding(finding, raw, raw * factor));
            }
        }

        Map<CloudFindingSeverity, SeverityAccumulator> severityAcc = new EnumMap<>(CloudFindingSeverity.class);
        for (CloudFindingSeverity sev : SEVERITY_DISPLAY_ORDER) {
            severityAcc.put(sev, new SeverityAccumulator());
        }

        Map<String, CategoryAccumulator> categoryAcc = new LinkedHashMap<>();
        long openCount = 0;
        long ackCount = 0;
        double rawSum = 0.0;
        double majorSum = 0.0;
        double minorSum = 0.0;

        for (ScoredFinding sf : scoredFindings) {
            CloudFinding f = sf.finding();
            CloudFindingSeverity sev = f.getSeverity() != null ? f.getSeverity() : CloudFindingSeverity.INFO;
            if (f.getStatus() == CloudFindingStatus.ACKNOWLEDGED) {
                ackCount++;
            } else {
                openCount++;
            }

            rawSum += sf.rawPoints();
            if (sev == CloudFindingSeverity.LOW || sev == CloudFindingSeverity.INFO) {
                minorSum += sf.effectivePoints();
            } else {
                majorSum += sf.effectivePoints();
            }

            SeverityAccumulator sa = severityAcc.get(sev);
            if (f.getStatus() == CloudFindingStatus.ACKNOWLEDGED) {
                sa.acknowledgedCount++;
            } else {
                sa.openCount++;
            }
            sa.rawPoints += sf.rawPoints();
            sa.effectivePoints += sf.effectivePoints();

            String category = safeStr(f.getFindingType());
            CategoryAccumulator ca = categoryAcc.computeIfAbsent(category, k -> new CategoryAccumulator());
            ca.count++;
            ca.effectivePoints += sf.effectivePoints();
        }

        double cappedMinorSum = Math.min(LOW_INFO_POINTS_CAP, minorSum);
        double totalWeighted = majorSum + cappedMinorSum;
        int score = normalizeScore(totalWeighted);
        RiskLevel riskLevel = classifyRiskLevel(score);

        Map<String, RiskSeverityBreakdown> severityBreakdown = new LinkedHashMap<>();
        for (CloudFindingSeverity sev : SEVERITY_DISPLAY_ORDER) {
            SeverityAccumulator sa = severityAcc.get(sev);
            severityBreakdown.put(
                    sev.name(),
                    new RiskSeverityBreakdown(
                            sa.openCount,
                            sa.acknowledgedCount,
                            round2(sa.rawPoints),
                            round2(sa.effectivePoints)
                    )
            );
        }

        Map<String, RiskCategoryBreakdown> categoryBreakdown = new LinkedHashMap<>();
        categoryAcc.entrySet().stream()
                .sorted(Map.Entry.<String, CategoryAccumulator>comparingByValue(
                                Comparator.comparingDouble((CategoryAccumulator c) -> c.effectivePoints).reversed())
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(entry -> categoryBreakdown.put(
                        entry.getKey(),
                        new RiskCategoryBreakdown(entry.getValue().count, round2(entry.getValue().effectivePoints))
                ));

        List<RiskDriverItem> topDrivers = scoredFindings.stream()
                .sorted(Comparator
                        .comparingDouble(ScoredFinding::effectivePoints).reversed()
                        .thenComparing(sf -> severityRank(sf.finding().getSeverity()), Comparator.reverseOrder())
                        .thenComparing(sf -> safeStr(sf.finding().getRuleId()))
                        .thenComparing(sf -> sf.finding().getId() != null ? sf.finding().getId().toString() : ""))
                .limit(MAX_TOP_DRIVERS)
                .map(sf -> new RiskDriverItem(
                        sf.finding().getId(),
                        sf.finding().getCloudConnectionId(),
                        sf.finding().getResourceId(),
                        sf.finding().getRuleId(),
                        sf.finding().getFindingType(),
                        sf.finding().getSeverity(),
                        sf.finding().getStatus(),
                        sf.finding().getTitle(),
                        round2(sf.effectivePoints())
                ))
                .toList();

        return new ScoreComputation(
                score,
                riskLevel,
                rawSum,
                totalWeighted,
                scoredFindings.size(),
                openCount,
                ackCount,
                severityBreakdown,
                categoryBreakdown,
                topDrivers
        );
    }

    private List<ConnectionRiskSummary> buildConnectionBreakdown(
            List<CloudFinding> activeFindings,
            Map<UUID, String> connectionNamesById) {

        Map<UUID, List<CloudFinding>> byConnection = new LinkedHashMap<>();
        for (UUID connId : connectionNamesById.keySet()) {
            byConnection.put(connId, new ArrayList<>());
        }
        for (CloudFinding finding : activeFindings) {
            if (finding.getCloudConnectionId() != null) {
                byConnection
                        .computeIfAbsent(finding.getCloudConnectionId(), k -> new ArrayList<>())
                        .add(finding);
            }
        }

        return byConnection.entrySet().stream()
                .map(entry -> {
                    UUID connId = entry.getKey();
                    ScoreComputation connScore = computeScore(entry.getValue());
                    String name = connectionNamesById.getOrDefault(connId, connId.toString());
                    return new ConnectionRiskSummary(
                            connId,
                            name,
                            connScore.score(),
                            connScore.riskLevel(),
                            connScore.activeCount()
                    );
                })
                .sorted(Comparator
                        .comparingInt(ConnectionRiskSummary::score).reversed()
                        .thenComparing(ConnectionRiskSummary::connectionName)
                        .thenComparing(c -> c.cloudConnectionId().toString()))
                .toList();
    }

    public static int normalizeScore(double totalWeightedPoints) {
        if (totalWeightedPoints <= 0.0) {
            return 0;
        }
        long rounded = Math.round(100.0 * totalWeightedPoints / (totalWeightedPoints + NORMALIZATION_K));
        return (int) Math.min(100L, Math.max(0L, rounded));
    }

    public static RiskLevel classifyRiskLevel(int score) {
        if (score >= 70) {
            return RiskLevel.CRITICAL;
        }
        if (score >= 45) {
            return RiskLevel.HIGH;
        }
        if (score >= 20) {
            return RiskLevel.MODERATE;
        }
        return RiskLevel.LOW;
    }

    private double rawPoints(CloudFinding finding) {
        double base = SEVERITY_WEIGHTS.getOrDefault(finding.getSeverity(), 1.0);
        double statusFactor = finding.getStatus() == CloudFindingStatus.ACKNOWLEDGED
                ? ACKNOWLEDGED_STATUS_WEIGHT
                : OPEN_STATUS_WEIGHT;
        double ruleFactor = RULE_MULTIPLIERS.getOrDefault(finding.getRuleId(), 1.0);
        return base * statusFactor * ruleFactor;
    }

    private int severityRank(CloudFindingSeverity severity) {
        if (severity == null) {
            return 0;
        }
        return switch (severity) {
            case CRITICAL -> 5;
            case HIGH -> 4;
            case MEDIUM -> 3;
            case LOW -> 2;
            case INFO -> 1;
        };
    }

    private String safeStr(String value) {
        return value != null ? value : "";
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record ResourceScopeKey(UUID cloudConnectionId, UUID resourceId) {
    }

    private record ScoredFinding(CloudFinding finding, double rawPoints, double effectivePoints) {
    }

    private static final class SeverityAccumulator {
        long openCount;
        long acknowledgedCount;
        double rawPoints;
        double effectivePoints;
    }

    private static final class CategoryAccumulator {
        long count;
        double effectivePoints;
    }

    private record ScoreComputation(
            int score,
            RiskLevel riskLevel,
            double rawWeightedPoints,
            double totalWeightedPoints,
            long activeCount,
            long openCount,
            long acknowledgedCount,
            Map<String, RiskSeverityBreakdown> breakdownBySeverity,
            Map<String, RiskCategoryBreakdown> breakdownByFindingType,
            List<RiskDriverItem> topDrivers
    ) {
    }
}
