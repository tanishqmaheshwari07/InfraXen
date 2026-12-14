package com.infraxen.cloud.remediation;

import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse.RemediationStep;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.findings.rules.Ec2PublicExposurePathRule;
import com.infraxen.cloud.findings.rules.Ec2PublicIpWithoutIgwPathRule;
import com.infraxen.cloud.findings.rules.MissingSubnetRelationshipRule;
import com.infraxen.cloud.findings.rules.MissingVpcRelationshipRule;
import com.infraxen.cloud.findings.rules.SecurityGroupUnrestrictedIngressRule;
import com.infraxen.cloud.findings.rules.StaleInventoryRule;
import com.infraxen.cloud.findings.rules.UnattachedEbsVolumeRule;
import com.infraxen.cloud.findings.rules.UnattachedNetworkInterfaceRule;
import com.infraxen.cloud.findings.rules.UnencryptedAttachedEbsRule;
import com.infraxen.cloud.findings.rules.UnusedNatGatewayRule;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class RemediationRecommendationCatalog {

    public RemediationRecommendationResponse recommend(CloudFinding finding) {
        if (finding == null) {
            throw new IllegalArgumentException("finding must not be null");
        }

        Map<String, Object> evidence = finding.getEvidence() == null ? Map.of() : finding.getEvidence();
        String ruleId = finding.getRuleId() == null ? "" : finding.getRuleId().trim();

        RecommendationTemplate template = switch (ruleId) {
            case UnattachedEbsVolumeRule.RULE_ID -> unattachedEbsVolume(evidence);
            case MissingVpcRelationshipRule.RULE_ID -> missingVpcRelationship(evidence);
            case MissingSubnetRelationshipRule.RULE_ID -> missingSubnetRelationship(evidence);
            case UnattachedNetworkInterfaceRule.RULE_ID -> unattachedNetworkInterface(evidence);
            case StaleInventoryRule.RULE_ID -> staleInventory(evidence);
            case StaleInventoryRule.RESOURCE_RULE_ID -> staleResource(evidence);
            case Ec2PublicExposurePathRule.RULE_ID -> ec2PublicExposurePath(evidence);
            case Ec2PublicIpWithoutIgwPathRule.RULE_ID -> ec2PublicIpWithoutIgwPath(evidence);
            case SecurityGroupUnrestrictedIngressRule.RULE_ID -> securityGroupUnrestrictedIngress(evidence);
            case UnusedNatGatewayRule.RULE_ID -> unusedNatGateway(evidence);
            case UnencryptedAttachedEbsRule.RULE_ID -> unencryptedAttachedEbs(evidence);
            default -> unknownRuleFallback(ruleId, finding.getSeverity());
        };

        return new RemediationRecommendationResponse(
                finding.getId(),
                finding.getRuleId(),
                finding.getTitle(),
                finding.getFindingType(),
                finding.getSeverity(),
                finding.getStatus(),
                finding.getResourceId(),
                finding.getCloudConnectionId(),
                template.rootCause(),
                template.whyItMatters(),
                template.recommendedAction(),
                template.recommendedSteps(),
                template.priority(),
                template.safetyLevel(),
                template.reversible(),
                template.requiresManualApproval(),
                template.impactWarning(),
                template.prerequisites(),
                template.expectedOutcome(),
                template.verificationSteps(),
                false
        );
    }

    private RecommendationTemplate unattachedEbsVolume(Map<String, Object> evidence) {
        String volumeId = str(evidence, "volumeId", "the EBS volume");
        String sizeGiB = str(evidence, "sizeGiB", "");
        String sizeContext = sizeGiB.isBlank() ? "" : " (" + sizeGiB + " GiB)";

        return new RecommendationTemplate(
                "EBS volume " + volumeId + sizeContext + " is in an available/unattached state with zero active EC2 attachment relationships in discovered inventory.",
                "Unattached EBS volumes continue incurring storage charges and may represent leftover storage from terminated instances or uncleaned IaC teardowns.",
                "Verify workload ownership and backup requirements before taking manual snapshot, reattachment, or decommissioning action in AWS.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Confirm volume ownership and retention intent",
                                "Check tags, creation history, and IaC state for " + volumeId + " to determine whether it is intentionally retained for disaster recovery or standby workloads.", false),
                        step(2, RemediationStepType.PREREQUISITE, "Ensure snapshot backup exists",
                                "Confirm a recent EBS snapshot exists or create a manual backup snapshot in AWS before any decommissioning action.", true),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Reattach or manually decommission in AWS",
                                "If the volume is genuinely orphaned and backed up, delete or archive it manually via the AWS Console, AWS CLI, or your IaC pipeline.", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run InfraXen discovery",
                                "Trigger discovery in InfraXen and confirm the finding transitions to RESOLVED.", false)
                ),
                RemediationPriority.MEDIUM,
                RemediationSafetyLevel.HIGH_IMPACT,
                false,
                true,
                "Deleting an EBS volume permanently destroys its data unless a snapshot exists. Confirm ownership and backups before deletion.",
                List.of(
                        "Confirm no scheduled batch or standby EC2 instance expects to attach " + volumeId + ".",
                        "Verify backup/snapshot retention compliance before decommissioning."
                ),
                "Orphaned EBS storage cost is eliminated or the intentionally retained volume is documented and acknowledged.",
                List.of(
                        "Verify volume state in AWS EC2 Console or IaC state.",
                        "Run InfraXen cloud discovery and confirm the finding is RESOLVED (or mark ACKNOWLEDGED if intentionally retained)."
                )
        );
    }

    private RecommendationTemplate missingVpcRelationship(Map<String, Object> evidence) {
        String resourceType = str(evidence, "resourceType", "resource");
        String externalId = str(evidence, "externalResourceId", "the affected resource");
        String missingVpcId = str(evidence, "missingVpcId", "the referenced VPC");

        return new RecommendationTemplate(
                "Discovered " + resourceType + " (" + externalId + ") references " + missingVpcId + ", which could not be resolved to an active VPC node during relationship reconciliation.",
                "Incomplete topology relationships can hide network exposure paths, prevent accurate dependency analysis, and cause false negatives in cross-resource risk rules.",
                "Investigate discovery coverage, IAM read permissions, and regional scope before concluding the VPC is misconfigured.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Inspect discovery scope and IAM permissions",
                                "Verify that the InfraXen IAM role has ec2:DescribeVpcs permissions in the connection's configured region and that the latest sync completed with status SUCCESS.", false),
                        step(2, RemediationStepType.INVESTIGATION, "Verify VPC lifecycle in AWS",
                                "Check in AWS whether " + missingVpcId + " is active in the same region or is a cross-account/peered VPC outside this connection's scope.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Restore permissions or clean up stale reference",
                                "If permissions were missing, update the read-only IAM policy; if the resource references a deleted or invalid VPC, remediate the configuration manually in AWS/IaC.", true),
                        step(4, RemediationStepType.VERIFICATION, "Run discovery and validate graph",
                                "Re-run discovery in InfraXen and verify the BELONGS_TO_VPC / RUNS_IN_VPC edge appears in Topology and Graph Validation.", false)
                ),
                RemediationPriority.MEDIUM,
                RemediationSafetyLevel.INVESTIGATION_ONLY,
                true,
                true,
                "Do not delete or modify network resources until confirming whether the missing VPC is due to discovery scope or cross-account peering.",
                List.of(
                        "Confirm latest cloud sync completed cleanly without partial AWS API authorization errors."
                ),
                "The VPC relationship is resolved in InfraXen's topology graph or confirmed as out-of-scope cross-account infrastructure.",
                List.of(
                        "Check Graph Validation (/app/validation) for missing VPC relationship findings.",
                        "Verify the resource node connects to its VPC in /app/topology."
                )
        );
    }

    private RecommendationTemplate missingSubnetRelationship(Map<String, Object> evidence) {
        String resourceType = str(evidence, "resourceType", "resource");
        String externalId = str(evidence, "externalResourceId", "the affected resource");
        String missingSubnetId = str(evidence, "missingSubnetId", "the referenced subnet");

        return new RecommendationTemplate(
                "Discovered " + resourceType + " (" + externalId + ") references " + missingSubnetId + ", which was not resolved to an active Subnet in the connection's inventory.",
                "Unresolved subnet links prevent InfraXen from evaluating route-table associations, IGW exposure paths, and network segmentation.",
                "Verify subnet discovery permissions and sync completeness before treating the resource as misconfigured.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Check ec2:DescribeSubnets coverage",
                                "Confirm the IAM role allows ec2:DescribeSubnets and that " + missingSubnetId + " exists in the connection's region.", false),
                        step(2, RemediationStepType.INVESTIGATION, "Review resource metadata in Inspector",
                                "Inspect the resource's discovered metadata for " + externalId + " to see if it is terminating or referencing a removed subnet.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Correct IAM policy or IaC subnet reference",
                                "Grant missing read-only describe permissions or update the resource's subnet configuration manually in AWS/IaC if invalid.", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery and check topology",
                                "Run discovery and confirm LOCATED_IN_SUBNET is reconciled cleanly.", false)
                ),
                RemediationPriority.MEDIUM,
                RemediationSafetyLevel.INVESTIGATION_ONLY,
                true,
                true,
                "Modifying subnet attachments or recreating instances/ENIs can interrupt live network traffic.",
                List.of(
                        "Ensure the latest discovery sync succeeded without DescribeSubnets errors."
                ),
                "Subnet topology links are restored and network path analysis can evaluate the workload accurately.",
                List.of(
                        "Confirm LOCATED_IN_SUBNET appears in Resource Inspector Graph Relationships.",
                        "Verify finding transitions to RESOLVED after sync."
                )
        );
    }

    private RecommendationTemplate unattachedNetworkInterface(Map<String, Object> evidence) {
        String eniId = str(evidence, "networkInterfaceId", "the network interface");
        String vpcId = str(evidence, "vpcId", "");
        String vpcNote = vpcId.isBlank() ? "" : " in " + vpcId;

        return new RecommendationTemplate(
                "Elastic Network Interface " + eniId + vpcNote + " is in an available/unattached state with no active EC2 attachment.",
                "Unused ENIs consume private IP addresses in subnets, clutter security-group mappings, and can block subnet or security-group cleanup.",
                "Verify whether " + eniId + " is reserved for a warm standby/failover workload before removing it manually in AWS.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Confirm ENI reservation or ownership",
                                "Review tags, requesterId, and private IP assignments for " + eniId + " to ensure it is not held for failover, Lambda/VPC endpoints, or static IP preservation.", false),
                        step(2, RemediationStepType.PREREQUISITE, "Verify no DNS or firewall rules depend on its IP",
                                "Check internal DNS records, load balancer target configs, or allowlists referencing this ENI's private IP.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Manually delete unused ENI in AWS",
                                "If confirmed unused, delete the ENI manually in the AWS EC2 Console or via your IaC stack.", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery in InfraXen",
                                "Trigger discovery and verify the ENI finding is RESOLVED.", false)
                ),
                RemediationPriority.LOW,
                RemediationSafetyLevel.LOW_IMPACT,
                false,
                true,
                "Deleting a reserved ENI releases its private IP address and may break failover or IP-allowlisted integrations.",
                List.of(
                        "Confirm no standby instance or external allowlist depends on the ENI's private IP."
                ),
                "Unused network interface clutter and IP allocation waste are removed.",
                List.of(
                        "Confirm ENI no longer appears in AWS EC2 Network Interfaces.",
                        "Run discovery and confirm the finding is RESOLVED."
                )
        );
    }

    private RecommendationTemplate staleInventory(Map<String, Object> evidence) {
        String syncStatus = str(evidence, "syncStatus", "UNKNOWN");
        String lastSuccess = str(evidence, "lastSuccessfulSyncAt", "unknown");

        return new RecommendationTemplate(
                "Cloud connection inventory has exceeded the staleness threshold (last successful sync: " + lastSuccess + ", current sync status: " + syncStatus + ").",
                "Stale inventory means findings, topology edges, and risk scores may no longer reflect actual AWS infrastructure state.",
                "Verify AWS IAM role connectivity and trigger a fresh discovery sync before trusting inventory or resolving findings.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Inspect recent sync history",
                                "Open Sync History (/app/sync-history) for this connection to inspect any STS AssumeRole, timeout, or AWS API errors.", false),
                        step(2, RemediationStepType.INVESTIGATION, "Verify AWS IAM Role and ExternalId",
                                "Run connection verification on /app/connections to confirm AWS STS AssumeRole still succeeds.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Run a fresh AWS discovery sync",
                                "Once connection verification succeeds, trigger discovery on /app/connections and wait for status SUCCESS.", true),
                        step(4, RemediationStepType.VERIFICATION, "Confirm fresh checkpoint",
                                "Verify Sync History shows SUCCESS and the stale inventory finding resolves.", false)
                ),
                RemediationPriority.HIGH,
                RemediationSafetyLevel.INVESTIGATION_ONLY,
                true,
                false,
                "Do not interpret missing or stale resources as deleted in AWS until a complete discovery sync succeeds.",
                List.of(
                        "Ensure AWS IAM role trust policy and read-only permissions remain intact."
                ),
                "Cloud inventory, topology, findings, and health snapshots reflect current AWS state.",
                List.of(
                        "Check Sync History for a completed SUCCESS run.",
                        "Confirm inventoryStale is false in Infrastructure Health Overview."
                )
        );
    }

    private RecommendationTemplate staleResource(Map<String, Object> evidence) {
        String resourceType = str(evidence, "resourceType", "resource");
        String externalId = str(evidence, "externalResourceId", "the resource");

        return new RecommendationTemplate(
                "Discovered " + resourceType + " (" + externalId + ") is marked STALE because it was not observed in the most recent discovery window.",
                "Stale resources may indicate out-of-band deletion, regional/permission drift, or an incomplete prior sync.",
                "Verify whether the resource still exists in AWS and run a clean discovery sync to reconcile its lifecycle.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Confirm resource presence in AWS",
                                "Check AWS Console or read-only CLI in the connection's region to verify whether " + externalId + " still exists.", false),
                        step(2, RemediationStepType.INVESTIGATION, "Review connection sync history",
                                "Verify recent sync runs completed cleanly without partial AWS API errors.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Run a full discovery sync",
                                "Trigger discovery in InfraXen so the resource is either refreshed to ACTIVE or transitioned to DELETED.", true),
                        step(4, RemediationStepType.VERIFICATION, "Verify lifecycle status in Inventory",
                                "Inspect the resource in /app/resources and confirm its lifecycle status matches AWS.", false)
                ),
                RemediationPriority.LOW,
                RemediationSafetyLevel.INVESTIGATION_ONLY,
                true,
                false,
                "A stale resource in InfraXen does not automatically mean the resource was deleted in AWS if discovery permissions changed.",
                List.of(
                        "Confirm connection IAM permissions cover the affected resource type."
                ),
                "Resource lifecycle status accurately matches live AWS state.",
                List.of(
                        "Check /app/resources lifecycle filter after discovery completes."
                )
        );
    }

    private RecommendationTemplate ec2PublicExposurePath(Map<String, Object> evidence) {
        String instanceId = str(evidence, "instanceId", "the EC2 instance");
        String publicIp = str(evidence, "publicIp", "a public IP");
        String igwId = str(evidence, "internetGatewayId", "an Internet Gateway");
        String routeTableId = str(evidence, "routeTableId", "its route table");

        return new RecommendationTemplate(
                "EC2 instance " + instanceId + " has " + publicIp + ", routes default traffic through " + igwId + " via " + routeTableId + ", and uses a security group with unrestricted ingress (0.0.0.0/0 or ::/0).",
                "A complete internet-reachable network path paired with unrestricted ingress exposes the instance directly to scanning, brute-force, and exploitation.",
                "Assess whether public internet exposure is required; restrict security group ingress CIDRs/ports or move the workload behind a private subnet / load balancer manually in AWS.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Verify whether public exposure is intentional",
                                "Confirm whether " + instanceId + " is an intentional public edge host or an internal workload that should not have a public IP or 0.0.0.0/0 ingress.", false),
                        step(2, RemediationStepType.PREREQUISITE, "Identify legitimate source CIDRs and ports",
                                "Gather the exact client, VPN, bastion, or load-balancer CIDR ranges and ports required before tightening rules.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Restrict Security Group ingress or remove public path in AWS",
                                "Manually narrow unrestricted ingress rules in the attached Security Group(s) (or relocate behind an ALB/private subnet via IaC/AWS Console).", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery and verify topology risk",
                                "Trigger InfraXen discovery and confirm the EC2 node no longer carries the EC2_PUBLIC_EXPOSURE_PATH finding.", false)
                ),
                RemediationPriority.IMMEDIATE,
                RemediationSafetyLevel.HIGH_IMPACT,
                true,
                true,
                "Tightening Security Group rules or removing public IP/IGW routes can immediately interrupt live inbound traffic if legitimate clients are not allowlisted first.",
                List.of(
                        "Document all authorized source IP ranges and ports before modifying Security Groups.",
                        "Coordinate changes with application owners and IaC definitions to avoid drift."
                ),
                "Unrestricted public ingress exposure is eliminated while preserving authorized traffic paths.",
                List.of(
                        "Test authorized application connectivity immediately after applying changes in AWS.",
                        "Run InfraXen discovery and confirm the finding transitions to RESOLVED."
                )
        );
    }

    private RecommendationTemplate ec2PublicIpWithoutIgwPath(Map<String, Object> evidence) {
        String instanceId = str(evidence, "instanceId", "the EC2 instance");
        String publicIp = str(evidence, "publicIp", "a public IP");

        return new RecommendationTemplate(
                "EC2 instance " + instanceId + " is assigned " + publicIp + ", though no active default route to an Internet Gateway was confirmed in discovered route tables.",
                "A public IP on an internal instance violates least-exposure posture and can become internet-reachable immediately if route tables are later changed.",
                "Verify whether the public IP is needed; if not, plan removal or migration to a private-only ENI/subnet configuration.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Confirm route table completeness and instance role",
                                "Inspect the subnet's effective route table and verify whether " + instanceId + " intentionally requires a public/Elastic IP.", false),
                        step(2, RemediationStepType.PREREQUISITE, "Check Elastic IP or outbound dependencies",
                                "Confirm no external partners allowlist " + publicIp + " and outbound traffic uses NAT/VPC endpoints if needed.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Disassociate unneeded Elastic IP or redeploy without public IP",
                                "Manually disassociate an unnecessary Elastic IP (or recreate/reconfigure private subnet auto-assign settings via IaC).", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery in InfraXen",
                                "Trigger discovery and confirm public IP exposure is cleared.", false)
                ),
                RemediationPriority.LOW,
                RemediationSafetyLevel.HIGH_IMPACT,
                true,
                true,
                "Disassociating an Elastic IP or changing public IP assignment can disrupt outbound/inbound integrations relying on that IP.",
                List.of(
                        "Verify whether the public IP is an Elastic IP referenced by DNS or external allowlists."
                ),
                "Internal EC2 workloads operate without unnecessary public IP addresses.",
                List.of(
                        "Verify instance network configuration in AWS EC2 Console.",
                        "Run discovery in InfraXen and confirm the finding is RESOLVED."
                )
        );
    }

    private RecommendationTemplate securityGroupUnrestrictedIngress(Map<String, Object> evidence) {
        String sgId = str(evidence, "securityGroupId", "the security group");

        return new RecommendationTemplate(
                "Active Security Group " + sgId + " allows unrestricted ingress (0.0.0.0/0 or ::/0) and is attached to active workload resources.",
                "Broad CIDR rules expose attached EC2 instances or network interfaces to unauthorized access if routed publicly or laterally within the VPC.",
                "Narrow unrestricted ingress rules in " + sgId + " to specific trusted source CIDRs and minimum required ports.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Review attached workloads and open ports",
                                "Inspect the evidence for " + sgId + " to see which ports/protocols allow 0.0.0.0/0 or ::/0 and which workloads use this group.", false),
                        step(2, RemediationStepType.PREREQUISITE, "Collect allowed source CIDRs / Security Groups",
                                "Identify the exact load balancer security groups, VPN CIDRs, or internal subnets that legitimately require access.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Restrict Security Group rules manually in AWS/IaC",
                                "Replace 0.0.0.0/0 and ::/0 rules in " + sgId + " with specific source CIDRs or referenced security groups.", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery and verify finding resolution",
                                "Trigger InfraXen discovery and confirm SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE transitions to RESOLVED.", false)
                ),
                RemediationPriority.HIGH,
                RemediationSafetyLevel.HIGH_IMPACT,
                true,
                true,
                "Removing 0.0.0.0/0 or ::/0 rules can drop legitimate external or health-check traffic if required source CIDRs are omitted.",
                List.of(
                        "Confirm all legitimate client, health-check, and monitoring CIDRs before editing " + sgId + "."
                ),
                "Security Group ingress is scoped to least-privilege source ranges and ports.",
                List.of(
                        "Validate application and health-check traffic after updating rules.",
                        "Re-run InfraXen discovery and verify the finding is RESOLVED."
                )
        );
    }

    private RecommendationTemplate unusedNatGateway(Map<String, Object> evidence) {
        String natId = str(evidence, "natGatewayId", "the NAT Gateway");
        String vpcId = str(evidence, "vpcId", "its VPC");

        return new RecommendationTemplate(
                "Active NAT Gateway " + natId + " in " + vpcId + " has no active route-table reference in discovered route tables.",
                "An active NAT Gateway incurs continuous hourly and data-processing charges even when no subnet route table points to it.",
                "Confirm no route tables, cross-account/peered routes, or upcoming deployments depend on " + natId + " before manual deletion in AWS.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Verify route tables and CloudWatch traffic metrics",
                                "Check all route tables in " + vpcId + " and inspect AWS CloudWatch BytesOutToDestination / ActiveConnectionCount metrics for " + natId + ".", false),
                        step(2, RemediationStepType.PREREQUISITE, "Confirm Elastic IP retention needs",
                                "Determine whether the associated Elastic IP must be retained for allowlisting before deleting the NAT Gateway.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Manually delete unused NAT Gateway in AWS/IaC",
                                "If traffic is zero and no route dependencies exist, remove " + natId + " via IaC or the AWS VPC Console.", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery in InfraXen",
                                "Run discovery and confirm the NAT Gateway finding transitions to RESOLVED.", false)
                ),
                RemediationPriority.MEDIUM,
                RemediationSafetyLevel.HIGH_IMPACT,
                false,
                true,
                "Deleting a NAT Gateway that is still referenced by an undiscovered or external route will break outbound internet access for private subnets.",
                List.of(
                        "Confirm CloudWatch metrics show zero active connections over a representative period.",
                        "Verify no IaC stack expects " + natId + " to remain provisioned."
                ),
                "Unnecessary NAT Gateway hourly cost is eliminated without disrupting private-subnet egress.",
                List.of(
                        "Verify private subnet outbound connectivity after change.",
                        "Run InfraXen discovery and confirm the finding is RESOLVED."
                )
        );
    }

    private RecommendationTemplate unencryptedAttachedEbs(Map<String, Object> evidence) {
        String instanceId = str(evidence, "instanceId", "the EC2 instance");
        String volumeCount = str(evidence, "unencryptedVolumeCount", "one or more");

        return new RecommendationTemplate(
                "EC2 instance " + instanceId + " has " + volumeCount + " attached EBS volume(s) without encryption enabled.",
                "Unencrypted EBS volumes and their derived snapshots do not protect data at rest with KMS encryption and commonly violate security compliance baselines.",
                "Assess data sensitivity and schedule a maintenance window to migrate unencrypted volumes using encrypted snapshots/replacement volumes in AWS.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Review attached unencrypted volumes",
                                "Inspect the finding evidence for " + instanceId + " to identify each unencrypted volume ID, device mapping, and total GiB.", false),
                        step(2, RemediationStepType.PREREQUISITE, "Plan backup and maintenance window",
                                "Schedule downtime or failover because replacing root/attached EBS volumes requires stopping the instance or detaching volumes.", false),
                        step(3, RemediationStepType.CORRECTIVE_ACTION, "Migrate to encrypted EBS volumes manually in AWS",
                                "Create snapshots of unencrypted volumes, copy them with KMS encryption enabled, create encrypted volumes, and swap attachments via IaC or AWS Console.", true),
                        step(4, RemediationStepType.VERIFICATION, "Re-run discovery and verify encryption",
                                "Trigger discovery in InfraXen and confirm EC2_UNENCRYPTED_ATTACHED_EBS resolves.", false)
                ),
                RemediationPriority.HIGH,
                RemediationSafetyLevel.HIGH_IMPACT,
                false,
                true,
                "Migrating attached EBS volumes to encrypted copies requires stopping the EC2 instance or detaching volumes, causing service interruption if not run during maintenance.",
                List.of(
                        "Verify application-consistent backups before snapshotting.",
                        "Confirm KMS key permissions for the EC2/IAM roles and enable EBS encryption by default in the region."
                ),
                "All attached EBS volumes on the instance are encrypted at rest with KMS.",
                List.of(
                        "Verify encrypted=true on all attached volumes in AWS EC2 Console.",
                        "Run InfraXen discovery and confirm the finding is RESOLVED."
                )
        );
    }

    private RecommendationTemplate unknownRuleFallback(String ruleId, CloudFindingSeverity severity) {
        String displayRule = ruleId.isBlank() ? "UNSPECIFIED_RULE" : ruleId;
        RemediationPriority priority = switch (severity == null ? CloudFindingSeverity.MEDIUM : severity) {
            case CRITICAL -> RemediationPriority.IMMEDIATE;
            case HIGH -> RemediationPriority.HIGH;
            case MEDIUM -> RemediationPriority.MEDIUM;
            case LOW, INFO -> RemediationPriority.LOW;
        };

        return new RecommendationTemplate(
                "This finding was recorded under rule '" + displayRule + "', which does not have a dedicated remediation playbook in the current catalog.",
                "Reviewing finding evidence and resource metadata ensures potential security, topology, or cost issues are investigated rather than silently ignored.",
                "Inspect the finding description, evidence payload, and affected resource manually before taking any AWS changes.",
                List.of(
                        step(1, RemediationStepType.INVESTIGATION, "Inspect finding evidence and affected resource",
                                "Review the structured evidence in InfraXen's finding drawer and Resource Inspector.", false),
                        step(2, RemediationStepType.CORRECTIVE_ACTION, "Verify state in AWS and remediate manually if confirmed",
                                "Confirm the condition in AWS Console/IaC and apply any needed changes manually.", true),
                        step(3, RemediationStepType.VERIFICATION, "Re-run discovery to verify resolution",
                                "Trigger a discovery sync in InfraXen and verify whether the finding resolves.", false)
                ),
                priority,
                RemediationSafetyLevel.INVESTIGATION_ONLY,
                true,
                true,
                "Do not apply infrastructure changes without confirming the exact finding evidence in AWS.",
                List.of("Review finding details and affected resource metadata."),
                "Condition is verified and either resolved in AWS or acknowledged with documented justification.",
                List.of("Re-run cloud discovery and inspect finding status.")
        );
    }

    private RemediationStep step(
            int order,
            RemediationStepType type,
            String title,
            String detail,
            boolean manualActionRequired) {
        return new RemediationStep(order, type, title, detail, manualActionRequired);
    }

    private String str(Map<String, Object> evidence, String key, String fallback) {
        if (evidence == null || key == null) {
            return fallback;
        }
        Object raw = evidence.get(key);
        if (raw == null) {
            return fallback;
        }
        String value = raw.toString().trim();
        return value.isEmpty() ? fallback : value;
    }

    private record RecommendationTemplate(
            String rootCause,
            String whyItMatters,
            String recommendedAction,
            List<RemediationStep> recommendedSteps,
            RemediationPriority priority,
            RemediationSafetyLevel safetyLevel,
            boolean reversible,
            boolean requiresManualApproval,
            String impactWarning,
            List<String> prerequisites,
            String expectedOutcome,
            List<String> verificationSteps
    ) {
    }
}
