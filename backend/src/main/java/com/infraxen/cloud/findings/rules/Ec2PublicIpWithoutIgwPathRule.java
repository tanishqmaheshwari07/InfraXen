package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.findings.EvaluatedFinding;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.findings.FindingRule;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer.InstanceNetworkAnalysis;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class Ec2PublicIpWithoutIgwPathRule implements FindingRule {

    public static final String RULE_ID = "EC2_PUBLIC_IP_WITHOUT_IGW_PATH";
    public static final String FINDING_TYPE = "NETWORK_EXPOSURE";

    private final NetworkPathAnalyzer networkPathAnalyzer;

    @Autowired
    public Ec2PublicIpWithoutIgwPathRule(NetworkPathAnalyzer networkPathAnalyzer) {
        this.networkPathAnalyzer = networkPathAnalyzer;
    }

    public Ec2PublicIpWithoutIgwPathRule() {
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
            if (analysis == null) {
                continue;
            }
            if (analysis.hasConfirmedPublicExposurePath()
                    || NetworkPathAnalyzer.CONTEXT_RESTRICTED_BY_SG.equals(analysis.contextStatus())) {
                continue;
            }

            boolean completeNoIgw = NetworkPathAnalyzer.CONTEXT_NO_IGW_DEFAULT_ROUTE.equals(analysis.contextStatus());
            CloudFindingSeverity severity = completeNoIgw
                    ? CloudFindingSeverity.LOW
                    : CloudFindingSeverity.INFO;

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("instanceId", resource.getExternalResourceId());
            evidence.put("publicIp", analysis.publicIp());
            if (analysis.vpcId() != null) {
                evidence.put("vpcId", analysis.vpcId());
            }
            if (analysis.subnet() != null) {
                evidence.put("subnetId", analysis.subnet().getExternalResourceId());
            }
            if (analysis.effectiveRouteTable() != null) {
                evidence.put("routeTableId", analysis.effectiveRouteTable().routeTable().getExternalResourceId());
                evidence.put("routeTableAssociationType", analysis.effectiveRouteTable().associationType());
            }
            evidence.put("contextStatus", analysis.contextStatus());
            evidence.put("hasUnverifiedIgwRouteReference", analysis.hasUnverifiedIgwRouteReference());
            evidence.put("verificationSummary", analysis.explanation());

            String label = resource.getResourceName() != null && !resource.getResourceName().isBlank()
                    ? resource.getResourceName()
                    : resource.getExternalResourceId();

            String title = completeNoIgw
                    ? "EC2 instance has public IP without active IGW default route: " + label
                    : "EC2 instance has public IP with incomplete network path context: " + label;

            String description = String.format(
                    "Running EC2 instance %s reports public IP %s, but a complete internet-gateway exposure path was not confirmed (%s). %s "
                            + "Public IP presence alone does not confirm internet reachability.",
                    resource.getExternalResourceId(),
                    analysis.publicIp(),
                    analysis.contextStatus(),
                    analysis.explanation()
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
