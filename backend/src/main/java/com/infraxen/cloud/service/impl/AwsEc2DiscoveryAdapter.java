
package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.*;

import java.time.Duration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

@Component
public class AwsEc2DiscoveryAdapter {

    private static final Logger logger =
            LoggerFactory.getLogger(AwsEc2DiscoveryAdapter.class);

    public List<CloudResource> discoverInstances(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "EC2_INSTANCE", "DescribeInstances", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (Reservation reservation : ec2Client.describeInstancesPaginator().reservations()) {
                for (Instance instance : reservation.instances()) {

                    CloudResource resource = new CloudResource();

                    resource.setCloudConnectionId(connection.getId());
                    resource.setProvider("AWS");
                    resource.setResourceType("EC2_INSTANCE");
                    resource.setExternalResourceId(instance.instanceId());

                    resource.setResourceName(instance.tags().stream()
                            .filter(tag -> "Name".equals(tag.key()))
                            .map(Tag::value)
                            .findFirst()
                            .orElse(instance.instanceId()));

                    resource.setRegion(connection.getRegion());
                    resource.setStatus(
                            instance.state() != null
                                    ? instance.state().nameAsString()
                                    : null
                    );

                    String availabilityZone =
                            instance.placement() != null
                                    && instance.placement().availabilityZone() != null
                                    ? instance.placement().availabilityZone()
                                    : "";

                    String launchTime =
                            instance.launchTime() != null
                                    ? instance.launchTime().toString()
                                    : "";

                    List<String> securityGroupIds =
                            instance.securityGroups() == null
                                    ? List.of()
                                    : instance.securityGroups().stream()
                                            .map(GroupIdentifier::groupId)
                                            .filter(Objects::nonNull)
                                            .toList();

                    String iamInstanceProfileArn =
                            instance.iamInstanceProfile() != null
                                    && instance.iamInstanceProfile().arn() != null
                                    ? instance.iamInstanceProfile().arn()
                                    : "";

                    resource.setDetails(Map.of(
                            "instanceType", instance.instanceTypeAsString() == null ? "" : instance.instanceTypeAsString(),
                            "vpcId", instance.vpcId() == null ? "" : instance.vpcId(),
                            "subnetId", instance.subnetId() == null ? "" : instance.subnetId(),
                            "privateIp", instance.privateIpAddress() == null ? "" : instance.privateIpAddress(),
                            "publicIp", instance.publicIpAddress() == null ? "" : instance.publicIpAddress(),

                            // Additional EC2 metadata
                            "availabilityZone", availabilityZone,
                            "launchTime", launchTime,
                            "securityGroupIds", securityGroupIds,
                            "iamInstanceProfileArn", iamInstanceProfileArn
                    ));

                    resources.add(resource);
                }
            }
            return resources;
        });
    }

    public List<CloudResource> discoverVpcs(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "VPC", "DescribeVpcs", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (Vpc vpc : ec2Client.describeVpcsPaginator().vpcs()) {

                CloudResource resource = new CloudResource();

                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("VPC");
                resource.setExternalResourceId(vpc.vpcId());

                resource.setResourceName(vpc.tags().stream()
                        .filter(tag -> "Name".equals(tag.key()))
                        .map(Tag::value)
                        .findFirst()
                        .orElse(vpc.vpcId()));

                resource.setRegion(connection.getRegion());
                resource.setStatus(vpc.stateAsString());

                resource.setDetails(Map.of(
                        "cidrBlock", vpc.cidrBlock() == null ? "" : vpc.cidrBlock(),
                        "isDefault", Boolean.TRUE.equals(vpc.isDefault())
                ));

                resources.add(resource);
            }
            return resources;
        });
    }

    public List<CloudResource> discoverVolumes(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "EBS_VOLUME", "DescribeVolumes", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (Volume volume : ec2Client.describeVolumesPaginator().volumes()) {

                CloudResource resource = new CloudResource();

                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("EBS_VOLUME");
                resource.setExternalResourceId(volume.volumeId());

                String resourceName = volume.tags() == null
                        ? volume.volumeId()
                        : volume.tags().stream()
                                .filter(tag -> "Name".equals(tag.key()))
                                .map(Tag::value)
                                .findFirst()
                                .orElse(volume.volumeId());

                resource.setResourceName(resourceName);
                resource.setRegion(connection.getRegion());
                resource.setStatus(volume.stateAsString());

                List<String> attachedInstanceIds = volume.attachments() == null
                        ? List.of()
                        : volume.attachments().stream()
                                .map(VolumeAttachment::instanceId)
                                .filter(Objects::nonNull)
                                .toList();

                resource.setDetails(Map.of(
                        "volumeType", volume.volumeTypeAsString() == null ? "" : volume.volumeTypeAsString(),
                        "sizeGiB", volume.size() == null ? 0 : volume.size(),
                        "availabilityZone", volume.availabilityZone() == null ? "" : volume.availabilityZone(),
                        "encrypted", Boolean.TRUE.equals(volume.encrypted()),
                        "snapshotId", volume.snapshotId() == null ? "" : volume.snapshotId(),
                        "attachedInstanceIds", attachedInstanceIds
                ));

                resources.add(resource);
            }
            return resources;
        });
    }

    public List<CloudResource> discoverSubnets(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "SUBNET", "DescribeSubnets", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (Subnet subnet : ec2Client.describeSubnetsPaginator().subnets()) {
                if (subnet.subnetId() == null || subnet.subnetId().isBlank()) {
                    continue;
                }

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("SUBNET");
                resource.setExternalResourceId(subnet.subnetId());

                String resourceName = subnet.tags() == null
                        ? subnet.subnetId()
                        : subnet.tags().stream()
                                .filter(tag -> "Name".equals(tag.key()))
                                .map(Tag::value)
                                .findFirst()
                                .orElse(subnet.subnetId());

                resource.setResourceName(resourceName);
                resource.setRegion(connection.getRegion());
                resource.setStatus(subnet.stateAsString());

                String accountId = connection.getAccountId() != null && !connection.getAccountId().isBlank()
                        ? connection.getAccountId()
                        : (subnet.ownerId() == null ? "" : subnet.ownerId());

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("subnetId", subnet.subnetId());
                details.put("vpcId", subnet.vpcId() == null ? "" : subnet.vpcId());
                details.put("availabilityZone", subnet.availabilityZone() == null ? "" : subnet.availabilityZone());
                details.put("cidrBlock", subnet.cidrBlock() == null ? "" : subnet.cidrBlock());
                details.put("availableIpAddressCount", subnet.availableIpAddressCount() == null ? 0 : subnet.availableIpAddressCount());
                details.put("state", subnet.stateAsString() == null ? "" : subnet.stateAsString());
                details.put("mapPublicIpOnLaunch", Boolean.TRUE.equals(subnet.mapPublicIpOnLaunch()));
                details.put("defaultForAz", Boolean.TRUE.equals(subnet.defaultForAz()));
                details.put("accountId", accountId);
                resource.setDetails(details);

                resources.add(resource);
            }
            return resources;
        });
    }

    public List<CloudResource> discoverSecurityGroups(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "SECURITY_GROUP", "DescribeSecurityGroups", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (SecurityGroup sg : ec2Client.describeSecurityGroupsPaginator().securityGroups()) {
                if (sg.groupId() == null || sg.groupId().isBlank()) {
                    continue;
                }

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("SECURITY_GROUP");
                resource.setExternalResourceId(sg.groupId());

                String fallbackName = sg.groupName() != null && !sg.groupName().isBlank()
                        ? sg.groupName()
                        : sg.groupId();
                String resourceName = sg.tags() == null
                        ? fallbackName
                        : sg.tags().stream()
                                .filter(tag -> "Name".equals(tag.key()))
                                .map(Tag::value)
                                .findFirst()
                                .orElse(fallbackName);

                resource.setResourceName(resourceName);
                resource.setRegion(connection.getRegion());
                resource.setStatus("ACTIVE");

                String accountId = connection.getAccountId() != null && !connection.getAccountId().isBlank()
                        ? connection.getAccountId()
                        : (sg.ownerId() == null ? "" : sg.ownerId());

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("groupId", sg.groupId());
                details.put("groupName", sg.groupName() == null ? "" : sg.groupName());
                details.put("description", sg.description() == null ? "" : sg.description());
                details.put("vpcId", sg.vpcId() == null ? "" : sg.vpcId());
                details.put("accountId", accountId);
                details.put("inboundRules", mapIpPermissions(sg.ipPermissions()));
                details.put("outboundRules", mapIpPermissions(sg.ipPermissionsEgress()));
                resource.setDetails(details);

                resources.add(resource);
            }
            return resources;
        });
    }

    private List<Map<String, Object>> mapIpPermissions(List<IpPermission> permissions) {
        if (permissions == null || permissions.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (IpPermission permission : permissions) {
            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("ipProtocol", permission.ipProtocol() == null ? "" : permission.ipProtocol());
            if (permission.fromPort() != null) {
                rule.put("fromPort", permission.fromPort());
            }
            if (permission.toPort() != null) {
                rule.put("toPort", permission.toPort());
            }
            List<String> ipv4Cidrs = permission.ipRanges() == null
                    ? List.of()
                    : permission.ipRanges().stream()
                            .map(IpRange::cidrIp)
                            .filter(Objects::nonNull)
                            .toList();
            List<String> ipv6Cidrs = permission.ipv6Ranges() == null
                    ? List.of()
                    : permission.ipv6Ranges().stream()
                            .map(Ipv6Range::cidrIpv6)
                            .filter(Objects::nonNull)
                            .toList();
            List<String> referencedGroupIds = permission.userIdGroupPairs() == null
                    ? List.of()
                    : permission.userIdGroupPairs().stream()
                            .map(UserIdGroupPair::groupId)
                            .filter(Objects::nonNull)
                            .toList();
            rule.put("cidrRanges", ipv4Cidrs);
            rule.put("ipv6Ranges", ipv6Cidrs);
            rule.put("referencedSecurityGroupIds", referencedGroupIds);
            mapped.add(rule);
        }
        return mapped;
    }

    public List<CloudResource> discoverNetworkInterfaces(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "NETWORK_INTERFACE", "DescribeNetworkInterfaces", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (NetworkInterface eni : ec2Client.describeNetworkInterfacesPaginator().networkInterfaces()) {
                if (eni.networkInterfaceId() == null || eni.networkInterfaceId().isBlank()) {
                    continue;
                }

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("NETWORK_INTERFACE");
                resource.setExternalResourceId(eni.networkInterfaceId());
                resource.setResourceName(extractNameTag(eni.tagSet(), eni.networkInterfaceId()));
                resource.setRegion(connection.getRegion());
                resource.setStatus(eni.statusAsString());

                List<String> privateIps = eni.privateIpAddresses() == null
                        ? List.of()
                        : eni.privateIpAddresses().stream()
                                .map(NetworkInterfacePrivateIpAddress::privateIpAddress)
                                .filter(s -> s != null && !s.isBlank())
                                .toList();

                List<String> securityGroupIds = eni.groups() == null
                        ? List.of()
                        : eni.groups().stream()
                                .map(GroupIdentifier::groupId)
                                .filter(s -> s != null && !s.isBlank())
                                .toList();

                String publicIp = eni.association() != null
                        ? safeString(eni.association().publicIp())
                        : "";
                String attachedInstanceId = eni.attachment() != null
                        ? safeString(eni.attachment().instanceId())
                        : "";

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("networkInterfaceId", eni.networkInterfaceId());
                details.put("vpcId", safeString(eni.vpcId()));
                details.put("subnetId", safeString(eni.subnetId()));
                details.put("availabilityZone", safeString(eni.availabilityZone()));
                details.put("interfaceType", safeString(eni.interfaceTypeAsString()));
                details.put("description", safeString(eni.description()));
                details.put("privateIpAddress", safeString(eni.privateIpAddress()));
                details.put("privateIpAddresses", privateIps);
                details.put("publicIp", publicIp);
                details.put("securityGroupIds", securityGroupIds);
                details.put("attachedInstanceId", attachedInstanceId);
                details.put("status", safeString(eni.statusAsString()));
                details.put("accountId", resolveAccountId(connection, eni.ownerId()));
                resource.setDetails(details);

                resources.add(resource);
            }
            return resources;
        });
    }

    public List<CloudResource> discoverRouteTables(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "ROUTE_TABLE", "DescribeRouteTables", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (RouteTable routeTable : ec2Client.describeRouteTablesPaginator().routeTables()) {
                if (routeTable.routeTableId() == null || routeTable.routeTableId().isBlank()) {
                    continue;
                }

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("ROUTE_TABLE");
                resource.setExternalResourceId(routeTable.routeTableId());
                resource.setResourceName(extractNameTag(routeTable.tags(), routeTable.routeTableId()));
                resource.setRegion(connection.getRegion());
                resource.setStatus("ACTIVE");

                boolean isMain = false;
                List<String> associatedSubnetIds = new ArrayList<>();
                List<Map<String, Object>> associations = new ArrayList<>();
                if (routeTable.associations() != null) {
                    for (RouteTableAssociation assoc : routeTable.associations()) {
                        if (Boolean.TRUE.equals(assoc.main())) {
                            isMain = true;
                        }
                        if (assoc.subnetId() != null && !assoc.subnetId().isBlank()) {
                            associatedSubnetIds.add(assoc.subnetId());
                        }
                        Map<String, Object> assocMap = new LinkedHashMap<>();
                        assocMap.put("associationId", safeString(assoc.routeTableAssociationId()));
                        assocMap.put("subnetId", safeString(assoc.subnetId()));
                        assocMap.put("gatewayId", safeString(assoc.gatewayId()));
                        assocMap.put("main", Boolean.TRUE.equals(assoc.main()));
                        assocMap.put("state", assoc.associationState() != null
                                ? safeString(assoc.associationState().stateAsString())
                                : "");
                        associations.add(assocMap);
                    }
                }

                List<Map<String, Object>> routes = new ArrayList<>();
                if (routeTable.routes() != null) {
                    for (Route route : routeTable.routes()) {
                        Map<String, Object> routeMap = new LinkedHashMap<>();
                        routeMap.put("destinationCidrBlock", safeString(route.destinationCidrBlock()));
                        routeMap.put("destinationIpv6CidrBlock", safeString(route.destinationIpv6CidrBlock()));
                        routeMap.put("destinationPrefixListId", safeString(route.destinationPrefixListId()));
                        routeMap.put("gatewayId", safeString(route.gatewayId()));
                        routeMap.put("natGatewayId", safeString(route.natGatewayId()));
                        routeMap.put("transitGatewayId", safeString(route.transitGatewayId()));
                        routeMap.put("vpcPeeringConnectionId", safeString(route.vpcPeeringConnectionId()));
                        routeMap.put("networkInterfaceId", safeString(route.networkInterfaceId()));
                        routeMap.put("instanceId", safeString(route.instanceId()));
                        routeMap.put("state", safeString(route.stateAsString()));
                        routeMap.put("origin", safeString(route.originAsString()));
                        routes.add(routeMap);
                    }
                }

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("routeTableId", routeTable.routeTableId());
                details.put("vpcId", safeString(routeTable.vpcId()));
                details.put("accountId", resolveAccountId(connection, routeTable.ownerId()));
                details.put("main", isMain);
                details.put("associatedSubnetIds", associatedSubnetIds.stream().distinct().toList());
                details.put("associations", associations);
                details.put("routes", routes);
                resource.setDetails(details);

                resources.add(resource);
            }
            return resources;
        });
    }

    public List<CloudResource> discoverInternetGateways(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "INTERNET_GATEWAY", "DescribeInternetGateways", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (InternetGateway igw : ec2Client.describeInternetGatewaysPaginator().internetGateways()) {
                if (igw.internetGatewayId() == null || igw.internetGatewayId().isBlank()) {
                    continue;
                }

                List<String> attachedVpcIds = new ArrayList<>();
                List<Map<String, Object>> attachments = new ArrayList<>();
                String primaryState = "DETACHED";

                if (igw.attachments() != null) {
                    for (InternetGatewayAttachment att : igw.attachments()) {
                        if (att.vpcId() != null && !att.vpcId().isBlank()) {
                            attachedVpcIds.add(att.vpcId());
                        }
                        String state = safeString(att.stateAsString());
                        if ("DETACHED".equals(primaryState) && !state.isBlank()) {
                            primaryState = state;
                        }
                        Map<String, Object> attMap = new LinkedHashMap<>();
                        attMap.put("vpcId", safeString(att.vpcId()));
                        attMap.put("state", state);
                        attachments.add(attMap);
                    }
                }

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("INTERNET_GATEWAY");
                resource.setExternalResourceId(igw.internetGatewayId());
                resource.setResourceName(extractNameTag(igw.tags(), igw.internetGatewayId()));
                resource.setRegion(connection.getRegion());
                resource.setStatus(primaryState);

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("internetGatewayId", igw.internetGatewayId());
                details.put("attachedVpcIds", attachedVpcIds.stream().distinct().toList());
                details.put("attachments", attachments);
                details.put("accountId", resolveAccountId(connection, igw.ownerId()));
                resource.setDetails(details);

                resources.add(resource);
            }
            return resources;
        });
    }

    public List<CloudResource> discoverNatGateways(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        return executeEc2Stage(connection, credentials, "NAT_GATEWAY", "DescribeNatGateways", ec2Client -> {
            List<CloudResource> resources = new ArrayList<>();
            for (NatGateway nat : ec2Client.describeNatGatewaysPaginator().natGateways()) {
                if (nat.natGatewayId() == null || nat.natGatewayId().isBlank()) {
                    continue;
                }

                List<String> privateIps = new ArrayList<>();
                List<String> publicIps = new ArrayList<>();
                List<String> allocationIds = new ArrayList<>();

                if (nat.natGatewayAddresses() != null) {
                    for (NatGatewayAddress addr : nat.natGatewayAddresses()) {
                        if (addr.privateIp() != null && !addr.privateIp().isBlank()) {
                            privateIps.add(addr.privateIp());
                        }
                        if (addr.publicIp() != null && !addr.publicIp().isBlank()) {
                            publicIps.add(addr.publicIp());
                        }
                        if (addr.allocationId() != null && !addr.allocationId().isBlank()) {
                            allocationIds.add(addr.allocationId());
                        }
                    }
                }

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("NAT_GATEWAY");
                resource.setExternalResourceId(nat.natGatewayId());
                resource.setResourceName(extractNameTag(nat.tags(), nat.natGatewayId()));
                resource.setRegion(connection.getRegion());
                resource.setStatus(nat.stateAsString());

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("natGatewayId", nat.natGatewayId());
                details.put("vpcId", safeString(nat.vpcId()));
                details.put("subnetId", safeString(nat.subnetId()));
                details.put("state", safeString(nat.stateAsString()));
                details.put("connectivityType", safeString(nat.connectivityTypeAsString()));
                details.put("privateIpAddresses", privateIps);
                details.put("publicIpAddresses", publicIps);
                details.put("allocationIds", allocationIds);
                details.put("accountId", safeString(connection.getAccountId()));
                resource.setDetails(details);

                resources.add(resource);
            }
            return resources;
        });
    }

    private List<CloudResource> executeEc2Stage(
            CloudConnection connection,
            AwsSessionCredentials credentials,
            String stage,
            String operationName,
            Function<Ec2Client, List<CloudResource>> action) {
        try (Ec2Client ec2Client = buildEc2Client(connection, credentials)) {
            return action.apply(ec2Client);
        } catch (AwsServiceException exception) {
            String errorCode = exception.awsErrorDetails() != null
                    ? exception.awsErrorDetails().errorCode()
                    : exception.getClass().getSimpleName();
            String errorMessage = exception.awsErrorDetails() != null
                    ? exception.awsErrorDetails().errorMessage()
                    : exception.getMessage();
            logger.error(
                    "AWS EC2 discovery failed stage={} operation={} connection={} region={} statusCode={} errorCode={} requestId={} message={}",
                    stage,
                    operationName,
                    connection.getId(),
                    connection.getRegion(),
                    exception.statusCode(),
                    errorCode,
                    exception.requestId(),
                    errorMessage
            );
            throw exception;
        }
    }

    private Ec2Client buildEc2Client(
            CloudConnection connection,
            AwsSessionCredentials credentials) {
        ClientOverrideConfiguration timeoutConfig = ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(30))
                .apiCallAttemptTimeout(Duration.ofSeconds(10))
                .build();
        var ec2Builder = Ec2Client.builder()
                .region(Region.of(connection.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(credentials));
        ec2Builder.overrideConfiguration(timeoutConfig);
        return ec2Builder.build();
    }

    private String extractNameTag(List<Tag> tags, String fallback) {
        if (tags == null) {
            return fallback;
        }
        return tags.stream()
                .filter(tag -> "Name".equals(tag.key()) && tag.value() != null && !tag.value().isBlank())
                .map(Tag::value)
                .findFirst()
                .orElse(fallback);
    }

    private String resolveAccountId(CloudConnection connection, String ownerId) {
        if (connection.getAccountId() != null && !connection.getAccountId().isBlank()) {
            return connection.getAccountId();
        }
        return safeString(ownerId);
    }

    private String safeString(String value) {
        return value == null ? "" : value;
    }
}
