package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;

public final class ResourceDiscoveryTestSupport {

    private ResourceDiscoveryTestSupport() {
    }

    public static AwsSessionCredentials assumeCustomerRole(
            ResourceDiscoveryServiceImpl service,
            CloudConnection connection) {
        return service.assumeCustomerRole(connection);
    }
}
