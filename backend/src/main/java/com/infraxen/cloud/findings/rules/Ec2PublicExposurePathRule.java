package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.findings.EvaluatedFinding;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.findings.FindingRule;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer.DefaultIgwRoute;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer.InstanceNetworkAnalysis;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer.UnrestrictedIngressRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class Ec2PublicExposurePathRule implements FindingRule {

    public static final String RULE_ID = "EC2_PUBLIC_EXPOSURE_PATH";
    public static final String FINDING_TYPE = "NETWORK_EXPOSURE";

    private final NetworkPathAnalyzer networkPathAnalyzer;

    @Autowired
    public Ec2PublicExposurePathRule(NetworkPathAnalyzer networkPathAnalyzer) {
        this.networkPathAnalyzer = networkPathAnalyzer;
    }

    public Ec2PublicExposurePathRule() {
        this(new NetworkPathAnalyzer());
    }

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public List<EvaluatedFinding> evaluate(FindingEvaluationContext context) {
        if (!context.hasCompletedSync() || context.isSyncRunning()) {
            return List.of();
        }

        List<EvaluatedFinding> findings = new ArrayList<>();
        for (CloudResource resource : context.getActiveResources()) {
            InstanceNetworkAnalysis analysis = networkPathAnalyzer.analyzeRunningPublicInstance(context, resource);
            if (analysis == null || !analysis.hasConfirmedPublicExposurePath()) {
                continue;
            }

            boolean sensitiveOrAllTraffic = analysis.hasSensitiveOrAllTrafficExposure();
            CloudFindingSeverity severity = sensitiveOrAllTraffic
                    ? CloudFindingSeverity.CRITICAL
                    : CloudFindingSeverity.HIGH;

            DefaultIgwRoute primaryRoute = analysis.activeIgwDefaultRoutes().get(0);
            List<String> defaultRouteCidrs = analysis.activeIgwDefaultRoutes().stream()
                    .map(DefaultIgwRoute::destinationCidr)
                    .distinct()
                    .toList();

            Set<String> exposedSgIds = new LinkedHashSet<>();
            List<Map<String, Object>> exposedRuleDetails = new ArrayList<>();
            for (UnrestrictedIngressRule rule : analysis.unrestrictedIngressRules()) {
                exposedSgIds.add(rule.securityGroupId());
                exposedRuleDetails.add(rule.toEvidenceMap());
            }

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("instanceId", resource.getExternalResourceId());
            evidence.put("publicIp", analysis.publicIp());
            if (analysis.vpcId() != null) {
                evidence.put("vpcId", analysis.vpcId());
            }
            evidence.put("subnetId", analysis.subnet().getExternalResourceId());
            evidence.put("routeTableId", analysis.effectiveRouteTable().routeTable().getExternalResourceId());
            evidence.put("routeTableAssociationType", analysis.effectiveRouteTable().associationType());
            evidence.put("internetGatewayId", primaryRoute.internetGateway().getExternalResourceId());
            evidence.put("defaultRouteCidr", primaryRoute.destinationCidr());
            evidence.put("defaultRouteCidrs", defaultRouteCidrs);
            evidence.put("exposedSecurityGroupIds", List.copyOf(exposedSgIds));
            evidence.put("exposedRules", exposedRuleDetails);
            evidence.put("sensitiveOrAllTrafficExposed", sensitiveOrAllTraffic);

            String label = resource.getResourceName() != null && !resource.getResourceName().isBlank()
                    ? resource.getResourceName()
                    : resource.getExternalResourceId();

            String title = sensitiveOrAllTraffic
                    ? "EC2 instance exposed to internet with unrestricted sensitive/all-traffic ingress: " + label
                    : "EC2 instance exposed to internet via IGW and unrestricted ingress: " + label;

            String description = String.format(
                    "Running EC2 instance %s has public IP %s, is located in subnet %s routed via %s (%s association) "
                            + "to attached internet gateway %s (%s), and uses security group(s) %s permitting unrestricted "
                            + "0.0.0.0/0 or ::/0 ingress. Evaluation reflects VPC route tables and security groups (host firewalls and NACLs are not evaluated).",
                    resource.getExternalResourceId(),
                    analysis.publicIp(),
                    analysis.subnet().getExternalResourceId(),
                    analysis.effectiveRouteTable().routeTable().getExternalResourceId(),
                    analysis.effectiveRouteTable().associationType(),
                    primaryRoute.internetGateway().getExternalResourceId(),
                    String.join(", ", defaultRouteCidrs),
                    String.join(", ", exposedSgIds)
            );

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    resource.getId(),
                    RULE_ID,
                    FINDING_TYPE,
                    severity,
                    title,
                    description,
                    evidence
            ));
        }
        return findings;
    }
}
