package com.infraxen.cloud.actions;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration properties for background execution outbox dispatch recovery and
 * expired worker lease recovery. Both schedulers default to disabled ({@code false}).
 */
@Configuration
@ConfigurationProperties(prefix = "infraxen.actions.execution.recovery")
@Getter
@Setter
public class ActionExecutionRecoveryProperties {

    private boolean outboxSchedulerEnabled = false;
    private boolean leaseSchedulerEnabled = false;
    private int outboxBatchSize = 20;
    private long outboxFixedDelayMs = 30_000L;
    private long leaseFixedDelayMs = 60_000L;
}
