
package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.core.pagination.sync.SdkIterable;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.Ec2ClientBuilder;
import software.amazon.awssdk.services.ec2.model.*;
import software.amazon.awssdk.services.ec2.paginators.DescribeInstancesIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeVolumesIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeVpcsIterable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AwsEc2DiscoveryAdapterTest {

    private AwsEc2DiscoveryAdapter adapter;
    private CloudConnection connection;
    private AwsSessionCredentials credentials;

    @BeforeEach
    void setUp() {
        adapter = new AwsEc2DiscoveryAdapter();
        connection = new CloudConnection();
        connection.setId(UUID.randomUUID());
        connection.setRegion("ap-south-1");
        credentials = AwsSessionCredentials.create(
                "ASIA_TEST",
                "SECRET_TEST",
                "SESSION_TEST"
        );
    }

    @Test
    void discoverInstances_paginatesAcrossReservationsAndMapsFields() {
        Instant launchTime = Instant.parse("2026-12-01T10:15:30Z");

        Instance taggedInstance = Instance.builder()
                .instanceId("i-001")
                .instanceType(InstanceType.T3_MICRO)
                .vpcId("vpc-001")
                .subnetId("subnet-001")
                .privateIpAddress("10.0.1.5")
                .publicIpAddress("13.232.1.5")
                .state(InstanceState.builder()
                        .name(InstanceStateName.RUNNING)
                        .build())
                .placement(Placement.builder()
                        .availabilityZone("ap-south-1a")
                        .build())
                .launchTime(launchTime)
                .securityGroups(
                        GroupIdentifier.builder()
                                .groupId("sg-001")
                                .groupName("web-security-group")
                                .build(),
                        GroupIdentifier.builder()
                                .groupId("sg-002")
                                .groupName("app-security-group")
                                .build()
                )
                .iamInstanceProfile(IamInstanceProfile.builder()
                        .arn("arn:aws:iam::769449464702:instance-profile/InfraXenEC2Profile")
                        .id("AIPATESTPROFILE")
                        .build())
                .tags(Tag.builder()
                        .key("Name")
                        .value("api-server")
                        .build())
                .build();

        Instance secondPageInstance = Instance.builder()
                .instanceId("i-002")
                .state(InstanceState.builder()
                        .name(InstanceStateName.STOPPED)
                        .build())
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeInstancesIterable paginator = mock(DescribeInstancesIterable.class);

        SdkIterable<Reservation> reservations = () -> List.of(
                Reservation.builder().instances(taggedInstance).build(),
                Reservation.builder().instances(secondPageInstance).build()
        ).iterator();

        when(ec2Client.describeInstancesPaginator()).thenReturn(paginator);
        when(paginator.reservations()).thenReturn(reservations);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results =
                    adapter.discoverInstances(connection, credentials);

            assertEquals(2, results.size());

            CloudResource first = results.get(0);

            assertEquals("EC2_INSTANCE", first.getResourceType());
            assertEquals("api-server", first.getResourceName());
            assertEquals("running", first.getStatus());

            assertEquals("t3.micro", first.getDetails().get("instanceType"));
            assertEquals("vpc-001", first.getDetails().get("vpcId"));
            assertEquals("subnet-001", first.getDetails().get("subnetId"));
            assertEquals("10.0.1.5", first.getDetails().get("privateIp"));
            assertEquals("13.232.1.5", first.getDetails().get("publicIp"));

            // Newly enriched EC2 metadata
            assertEquals(
                    "ap-south-1a",
                    first.getDetails().get("availabilityZone")
            );

            assertEquals(
                    launchTime.toString(),
                    first.getDetails().get("launchTime")
            );

            assertEquals(
                    List.of("sg-001", "sg-002"),
                    first.getDetails().get("securityGroupIds")
            );

            assertEquals(
                    "arn:aws:iam::769449464702:instance-profile/InfraXenEC2Profile",
                    first.getDetails().get("iamInstanceProfileArn")
            );

            CloudResource second = results.get(1);

            assertEquals("i-002", second.getResourceName());
            assertEquals("stopped", second.getStatus());
            assertEquals("", second.getDetails().get("publicIp"));
        }
    }

    @Test
    void discoverVpcs_paginatesAndMapsVpcFields() {
        Vpc vpc = Vpc.builder()
                .vpcId("vpc-001")
                .cidrBlock("10.0.0.0/16")
                .isDefault(true)
                .state(VpcState.AVAILABLE)
                .tags(Tag.builder()
                        .key("Name")
                        .value("prod-vpc")
                        .build())
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeVpcsIterable paginator = mock(DescribeVpcsIterable.class);

        SdkIterable<Vpc> vpcs = () -> List.of(vpc).iterator();

        when(ec2Client.describeVpcsPaginator()).thenReturn(paginator);
        when(paginator.vpcs()).thenReturn(vpcs);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results =
                    adapter.discoverVpcs(connection, credentials);

            assertEquals(1, results.size());

            assertEquals("VPC", results.get(0).getResourceType());
            assertEquals("prod-vpc", results.get(0).getResourceName());
            assertEquals("available", results.get(0).getStatus());
            assertEquals(
                    "10.0.0.0/16",
                    results.get(0).getDetails().get("cidrBlock")
            );
            assertEquals(
                    true,
                    results.get(0).getDetails().get("isDefault")
            );
        }
    }

    @Test
    void discoverVolumes_paginatesAndMapsEbsFields() {
        Volume volume = Volume.builder()
                .volumeId("vol-001")
                .volumeType(VolumeType.GP3)
                .size(50)
                .availabilityZone("ap-south-1a")
                .encrypted(true)
                .snapshotId("snap-001")
                .state(VolumeState.IN_USE)
                .attachments(
                        VolumeAttachment.builder()
                                .instanceId("i-001")
                                .build()
                )
                .tags(Tag.builder()
                        .key("Name")
                        .value("db-data")
                        .build())
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeVolumesIterable paginator = mock(DescribeVolumesIterable.class);

        SdkIterable<Volume> volumes = () -> List.of(volume).iterator();

        when(ec2Client.describeVolumesPaginator()).thenReturn(paginator);
        when(paginator.volumes()).thenReturn(volumes);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results =
                    adapter.discoverVolumes(connection, credentials);

            assertEquals(1, results.size());

            CloudResource res = results.get(0);

            assertEquals("EBS_VOLUME", res.getResourceType());
            assertEquals("db-data", res.getResourceName());
            assertEquals("in-use", res.getStatus());
            assertEquals("gp3", res.getDetails().get("volumeType"));
            assertEquals(50, res.getDetails().get("sizeGiB"));
            assertEquals(
                    "ap-south-1a",
                    res.getDetails().get("availabilityZone")
            );
            assertEquals(true, res.getDetails().get("encrypted"));
            assertEquals("snap-001", res.getDetails().get("snapshotId"));
            assertEquals(
                    List.of("i-001"),
                    res.getDetails().get("attachedInstanceIds")
            );
        }
    }

    @Test
    void discoverInstances_emptyResponse_returnsEmptyList() {
        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeInstancesIterable paginator = mock(DescribeInstancesIterable.class);

        SdkIterable<Reservation> empty =
                () -> List.<Reservation>of().iterator();

        when(ec2Client.describeInstancesPaginator()).thenReturn(paginator);
        when(paginator.reservations()).thenReturn(empty);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            assertTrue(
                    adapter.discoverInstances(connection, credentials).isEmpty()
            );
        }
    }

    @Test
    void discoverVpcs_ec2Exception_propagatesException() {
        Ec2Client ec2Client = mock(Ec2Client.class);

        when(ec2Client.describeVpcsPaginator())
                .thenThrow(
                        Ec2Exception.builder()
                                .message("UnauthorizedOperation")
                                .statusCode(403)
                                .build()
                );

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            assertThrows(
                    Ec2Exception.class,
                    () -> adapter.discoverVpcs(connection, credentials)
            );
        }
    }

    private MockedStatic<Ec2Client> mockEc2Builder(Ec2Client ec2Client) {
        Ec2ClientBuilder builder = mock(Ec2ClientBuilder.class);

        MockedStatic<Ec2Client> ec2Static = mockStatic(Ec2Client.class);

        ec2Static.when(Ec2Client::builder).thenReturn(builder);

        when(builder.region(any())).thenReturn(builder);
        when(builder.credentialsProvider(any())).thenReturn(builder);
        when(builder.build()).thenReturn(ec2Client);

        return ec2Static;
    }
}
