
package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class AwsEc2DiscoveryAdapter {

    public List<CloudResource> discoverInstances(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        List<CloudResource> resources = new ArrayList<>();

        try (Ec2Client ec2Client = Ec2Client.builder()
                .region(Region.of(connection.getRegion()))
                .credentialsProvider(
                        StaticCredentialsProvider.create(credentials)
                )
                .build()) {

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
        }

        return resources;
    }

    public List<CloudResource> discoverVpcs(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        List<CloudResource> resources = new ArrayList<>();

        try (Ec2Client ec2Client = Ec2Client.builder()
                .region(Region.of(connection.getRegion()))
                .credentialsProvider(
                        StaticCredentialsProvider.create(credentials)
                )
                .build()) {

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
        }

        return resources;
    }

    public List<CloudResource> discoverVolumes(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        List<CloudResource> resources = new ArrayList<>();

        try (Ec2Client ec2Client = Ec2Client.builder()
                .region(Region.of(connection.getRegion()))
                .credentialsProvider(
                        StaticCredentialsProvider.create(credentials)
                )
                .build()) {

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
        }

        return resources;
    }
}
