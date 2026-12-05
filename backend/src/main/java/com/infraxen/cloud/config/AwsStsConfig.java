
package com.infraxen.cloud.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.services.sts.StsClient;

@Configuration
public class AwsStsConfig {

    @Bean
    public StsClient stsClient() {
        return StsClient.builder()
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build();
    }
}
