package com.infraxen.cloud.config;

import com.infraxen.cloud.actions.AwsActionExecutionProperties;
import com.infraxen.cloud.actions.ExecutionBootstrapStsClientFactory;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration marker for AWS STS execution setup.
 * <p>
 * Intentionally does NOT expose a {@code DefaultCredentialsProvider}-backed {@code StsClient} bean.
 * Controlled execution must use {@link ExecutionBootstrapStsClientFactory} with explicit
 * {@link AwsActionExecutionProperties} bootstrap credentials so ambient profiles/EC2 metadata
 * credentials can never be used implicitly.
 */
@Configuration
public class AwsStsConfig {
}
