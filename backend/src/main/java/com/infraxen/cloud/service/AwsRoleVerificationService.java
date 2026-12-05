
package com.infraxen.cloud.service;

import com.infraxen.cloud.entity.CloudConnection;

public interface AwsRoleVerificationService {

    String verifyRoleAndGetAccountId(CloudConnection connection);
}
