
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
import software.amazon.awssdk.services.ec2.paginators.DescribeInternetGatewaysIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeNatGatewaysIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeNetworkInterfacesIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeRouteTablesIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeSecurityGroupsIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeSubnetsIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeVolumesIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeVpcsIterable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    @Test
    void discoverSubnets_paginatesAndMapsMetadata() {
        connection.setAccountId("123456789012");

        Subnet publicSubnet = Subnet.builder()
                .subnetId("subnet-001")
                .vpcId("vpc-001")
                .availabilityZone("ap-south-1a")
                .cidrBlock("10.0.1.0/24")
                .availableIpAddressCount(250)
                .state(SubnetState.AVAILABLE)
                .mapPublicIpOnLaunch(true)
                .defaultForAz(false)
                .tags(Tag.builder().key("Name").value("public-subnet-a").build())
                .build();

        Subnet privateSubnet = Subnet.builder()
                .subnetId("subnet-002")
                .vpcId("vpc-001")
                .availabilityZone("ap-south-1b")
                .cidrBlock("10.0.2.0/24")
                .availableIpAddressCount(251)
                .state(SubnetState.AVAILABLE)
                .mapPublicIpOnLaunch(false)
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeSubnetsIterable paginator = mock(DescribeSubnetsIterable.class);
        SdkIterable<Subnet> subnets = () -> List.of(publicSubnet, privateSubnet).iterator();

        when(ec2Client.describeSubnetsPaginator()).thenReturn(paginator);
        when(paginator.subnets()).thenReturn(subnets);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results = adapter.discoverSubnets(connection, credentials);

            assertEquals(2, results.size());
            CloudResource first = results.get(0);
            assertEquals("SUBNET", first.getResourceType());
            assertEquals("subnet-001", first.getExternalResourceId());
            assertEquals("public-subnet-a", first.getResourceName());
            assertEquals("ap-south-1", first.getRegion());
            assertEquals("available", first.getStatus());
            assertEquals("vpc-001", first.getDetails().get("vpcId"));
            assertEquals("ap-south-1a", first.getDetails().get("availabilityZone"));
            assertEquals("10.0.1.0/24", first.getDetails().get("cidrBlock"));
            assertEquals(250, first.getDetails().get("availableIpAddressCount"));
            assertEquals(true, first.getDetails().get("mapPublicIpOnLaunch"));
            assertEquals("123456789012", first.getDetails().get("accountId"));

            CloudResource second = results.get(1);
            assertEquals("subnet-002", second.getResourceName());
            assertEquals(false, second.getDetails().get("mapPublicIpOnLaunch"));
        }
    }

    @Test
    void discoverSecurityGroups_paginatesAndMapsInboundOutboundRules() {
        connection.setAccountId("123456789012");

        SecurityGroup webSg = SecurityGroup.builder()
                .groupId("sg-001")
                .groupName("web-sg")
                .description("Allow HTTPS ingress")
                .vpcId("vpc-001")
                .ipPermissions(IpPermission.builder()
                        .ipProtocol("tcp")
                        .fromPort(443)
                        .toPort(443)
                        .ipRanges(IpRange.builder().cidrIp("0.0.0.0/0").build())
                        .userIdGroupPairs(UserIdGroupPair.builder().groupId("sg-002").build())
                        .build())
                .ipPermissionsEgress(IpPermission.builder()
                        .ipProtocol("-1")
                        .ipRanges(IpRange.builder().cidrIp("0.0.0.0/0").build())
                        .build())
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeSecurityGroupsIterable paginator = mock(DescribeSecurityGroupsIterable.class);
        SdkIterable<SecurityGroup> groups = () -> List.of(webSg).iterator();

        when(ec2Client.describeSecurityGroupsPaginator()).thenReturn(paginator);
        when(paginator.securityGroups()).thenReturn(groups);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results = adapter.discoverSecurityGroups(connection, credentials);

            assertEquals(1, results.size());
            CloudResource sg = results.get(0);
            assertEquals("SECURITY_GROUP", sg.getResourceType());
            assertEquals("sg-001", sg.getExternalResourceId());
            assertEquals("web-sg", sg.getResourceName());
            assertEquals("ACTIVE", sg.getStatus());
            assertEquals("Allow HTTPS ingress", sg.getDetails().get("description"));
            assertEquals("vpc-001", sg.getDetails().get("vpcId"));
            assertEquals("123456789012", sg.getDetails().get("accountId"));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> inbound = (List<Map<String, Object>>) sg.getDetails().get("inboundRules");
            assertEquals(1, inbound.size());
            assertEquals("tcp", inbound.get(0).get("ipProtocol"));
            assertEquals(443, inbound.get(0).get("fromPort"));
            assertEquals(List.of("0.0.0.0/0"), inbound.get(0).get("cidrRanges"));
            assertEquals(List.of("sg-002"), inbound.get(0).get("referencedSecurityGroupIds"));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> outbound = (List<Map<String, Object>>) sg.getDetails().get("outboundRules");
            assertEquals(1, outbound.size());
            assertEquals("-1", outbound.get(0).get("ipProtocol"));
        }
    }

    @Test
    void discoverNetworkInterfaces_mapsAttachedAndUnattachedEnisSafely() {
        connection.setAccountId("123456789012");

        NetworkInterface attachedEni = NetworkInterface.builder()
                .networkInterfaceId("eni-001")
                .vpcId("vpc-001")
                .subnetId("subnet-001")
                .availabilityZone("ap-south-1a")
                .interfaceType(NetworkInterfaceType.INTERFACE)
                .description("Primary ENI")
                .privateIpAddress("10.0.1.10")
                .privateIpAddresses(
                        NetworkInterfacePrivateIpAddress.builder().privateIpAddress("10.0.1.10").build(),
                        NetworkInterfacePrivateIpAddress.builder().privateIpAddress("10.0.1.11").build()
                )
                .association(NetworkInterfaceAssociation.builder().publicIp("13.232.10.10").build())
                .groups(
                        GroupIdentifier.builder().groupId("sg-001").build(),
                        GroupIdentifier.builder().groupId("sg-002").build()
                )
                .attachment(NetworkInterfaceAttachment.builder().instanceId("i-001").build())
                .status(NetworkInterfaceStatus.IN_USE)
                .tagSet(Tag.builder().key("Name").value("web-eni").build())
                .build();

        NetworkInterface unattachedEni = NetworkInterface.builder()
                .networkInterfaceId("eni-002")
                .status(NetworkInterfaceStatus.AVAILABLE)
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeNetworkInterfacesIterable paginator = mock(DescribeNetworkInterfacesIterable.class);
        when(ec2Client.describeNetworkInterfacesPaginator()).thenReturn(paginator);
        when(paginator.networkInterfaces()).thenReturn(() -> List.of(attachedEni, unattachedEni).iterator());

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results = adapter.discoverNetworkInterfaces(connection, credentials);

            assertEquals(2, results.size());
            CloudResource first = results.get(0);
            assertEquals("NETWORK_INTERFACE", first.getResourceType());
            assertEquals("web-eni", first.getResourceName());
            assertEquals("i-001", first.getDetails().get("attachedInstanceId"));
            assertEquals("13.232.10.10", first.getDetails().get("publicIp"));
            assertEquals(List.of("10.0.1.10", "10.0.1.11"), first.getDetails().get("privateIpAddresses"));
            assertEquals(List.of("sg-001", "sg-002"), first.getDetails().get("securityGroupIds"));

            CloudResource second = results.get(1);
            assertEquals("eni-002", second.getResourceName());
            assertEquals("", second.getDetails().get("attachedInstanceId"));
            assertEquals("", second.getDetails().get("publicIp"));
        }
    }

    @Test
    void discoverRouteTables_mapsRoutesAssociationsAndMainIndicator() {
        connection.setAccountId("123456789012");

        RouteTable rt = RouteTable.builder()
                .routeTableId("rtb-001")
                .vpcId("vpc-001")
                .associations(
                        RouteTableAssociation.builder()
                                .routeTableAssociationId("rtbassoc-1")
                                .main(true)
                                .build(),
                        RouteTableAssociation.builder()
                                .routeTableAssociationId("rtbassoc-2")
                                .subnetId("subnet-001")
                                .main(false)
                                .associationState(RouteTableAssociationState.builder()
                                        .state(RouteTableAssociationStateCode.ASSOCIATED)
                                        .build())
                                .build()
                )
                .routes(
                        Route.builder()
                                .destinationCidrBlock("10.0.0.0/16")
                                .gatewayId("local")
                                .state(RouteState.ACTIVE)
                                .origin(RouteOrigin.CREATE_ROUTE_TABLE)
                                .build(),
                        Route.builder()
                                .destinationCidrBlock("0.0.0.0/0")
                                .gatewayId("igw-001")
                                .state(RouteState.ACTIVE)
                                .origin(RouteOrigin.CREATE_ROUTE)
                                .build(),
                        Route.builder()
                                .destinationIpv6CidrBlock("::/0")
                                .natGatewayId("nat-001")
                                .state(RouteState.ACTIVE)
                                .origin(RouteOrigin.CREATE_ROUTE)
                                .build()
                )
                .tags(Tag.builder().key("Name").value("public-rtb").build())
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeRouteTablesIterable paginator = mock(DescribeRouteTablesIterable.class);
        when(ec2Client.describeRouteTablesPaginator()).thenReturn(paginator);
        when(paginator.routeTables()).thenReturn(() -> List.of(rt).iterator());

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> results = adapter.discoverRouteTables(connection, credentials);

            assertEquals(1, results.size());
            CloudResource mapped = results.get(0);
            assertEquals("ROUTE_TABLE", mapped.getResourceType());
            assertEquals("public-rtb", mapped.getResourceName());
            assertEquals(true, mapped.getDetails().get("main"));
            assertEquals(List.of("subnet-001"), mapped.getDetails().get("associatedSubnetIds"));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> routes = (List<Map<String, Object>>) mapped.getDetails().get("routes");
            assertEquals(3, routes.size());
            assertEquals("igw-001", routes.get(1).get("gatewayId"));
            assertEquals("::/0", routes.get(2).get("destinationIpv6CidrBlock"));
            assertEquals("nat-001", routes.get(2).get("natGatewayId"));
        }
    }

    @Test
    void discoverInternetGatewaysAndNatGateways_mapsAttachedAndPrivateGateways() {
        connection.setAccountId("123456789012");

        InternetGateway igw = InternetGateway.builder()
                .internetGatewayId("igw-001")
                .attachments(InternetGatewayAttachment.builder()
                        .vpcId("vpc-001")
                        .state("available")
                        .build())
                .tags(Tag.builder().key("Name").value("main-igw").build())
                .build();

        NatGateway publicNat = NatGateway.builder()
                .natGatewayId("nat-001")
                .vpcId("vpc-001")
                .subnetId("subnet-001")
                .state(NatGatewayState.AVAILABLE)
                .connectivityType(ConnectivityType.PUBLIC)
                .natGatewayAddresses(NatGatewayAddress.builder()
                        .privateIp("10.0.1.50")
                        .publicIp("3.109.1.50")
                        .allocationId("eipalloc-001")
                        .build())
                .build();

        NatGateway privateNat = NatGateway.builder()
                .natGatewayId("nat-002")
                .vpcId("vpc-001")
                .subnetId("subnet-002")
                .state(NatGatewayState.AVAILABLE)
                .connectivityType(ConnectivityType.PRIVATE)
                .natGatewayAddresses(NatGatewayAddress.builder()
                        .privateIp("10.0.2.50")
                        .build())
                .build();

        Ec2Client ec2Client = mock(Ec2Client.class);
        DescribeInternetGatewaysIterable igwPaginator = mock(DescribeInternetGatewaysIterable.class);
        DescribeNatGatewaysIterable natPaginator = mock(DescribeNatGatewaysIterable.class);
        when(ec2Client.describeInternetGatewaysPaginator()).thenReturn(igwPaginator);
        when(igwPaginator.internetGateways()).thenReturn(() -> List.of(igw).iterator());
        when(ec2Client.describeNatGatewaysPaginator()).thenReturn(natPaginator);
        when(natPaginator.natGateways()).thenReturn(() -> List.of(publicNat, privateNat).iterator());

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            List<CloudResource> igws = adapter.discoverInternetGateways(connection, credentials);
            assertEquals(1, igws.size());
            assertEquals("INTERNET_GATEWAY", igws.get(0).getResourceType());
            assertEquals(List.of("vpc-001"), igws.get(0).getDetails().get("attachedVpcIds"));

            List<CloudResource> nats = adapter.discoverNatGateways(connection, credentials);
            assertEquals(2, nats.size());
            assertEquals("NAT_GATEWAY", nats.get(0).getResourceType());
            assertEquals(List.of("3.109.1.50"), nats.get(0).getDetails().get("publicIpAddresses"));
            assertEquals(List.of("eipalloc-001"), nats.get(0).getDetails().get("allocationIds"));
            assertEquals(List.of(), nats.get(1).getDetails().get("publicIpAddresses"));
        }
    }

    @Test
    void discoverNatGateways_rethrowsUnauthorizedOperationWithDiagnosticsIntact() {
        Ec2Client ec2Client = mock(Ec2Client.class);
        Ec2Exception unauthorized = (Ec2Exception) Ec2Exception.builder()
                .statusCode(403)
                .requestId("req-unauthorized-123")
                .awsErrorDetails(software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder()
                        .errorCode("UnauthorizedOperation")
                        .errorMessage("You are not authorized to perform this operation.")
                        .build())
                .build();
        when(ec2Client.describeNatGatewaysPaginator()).thenThrow(unauthorized);

        try (MockedStatic<Ec2Client> ec2Static = mockEc2Builder(ec2Client)) {
            Ec2Exception thrown = assertThrows(
                    Ec2Exception.class,
                    () -> adapter.discoverNatGateways(connection, credentials)
            );
            assertEquals(403, thrown.statusCode());
            assertEquals("req-unauthorized-123", thrown.requestId());
            assertEquals("UnauthorizedOperation", thrown.awsErrorDetails().errorCode());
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
