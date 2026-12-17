package com.infraxen.cloud.messaging;

import com.infraxen.cloud.actions.ActionExecutionRecoveryProperties;
import com.infraxen.cloud.actions.InfrastructureActionExecutionProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;

/**
 * Configurable background recovery sweeps for execution outbox dispatch and expired
 * worker leases. Remains completely inactive when execution or the respective
 * scheduler flag is disabled.
 */
@Component
@EnableScheduling
@RequiredArgsConstructor
public class ActionExecutionRecoveryScheduler {

    private final InfrastructureActionExecutionProperties executionProperties;
    private final ActionExecutionRecoveryProperties recoveryProperties;
    private final ActionExecutionDispatchService dispatchService;
    private final ActionExecutionWorkerService workerService;

    @Scheduled(fixedDelayString = "${infraxen.actions.execution.recovery.outbox-fixed-delay-ms:30000}")
    public int runOutboxRecoverySweep() {
        if (executionProperties == null
                || !executionProperties.isExecutionEnabled()
                || recoveryProperties == null
                || !recoveryProperties.isOutboxSchedulerEnabled()) {
            return 0;
        }
        return dispatchService.dispatchPendingOutboxBatch(recoveryProperties.getOutboxBatchSize());
    }

    @Scheduled(fixedDelayString = "${infraxen.actions.execution.recovery.lease-fixed-delay-ms:60000}")
    public int runLeaseRecoverySweep() {
        if (executionProperties == null
                || !executionProperties.isExecutionEnabled()
                || recoveryProperties == null
                || !recoveryProperties.isLeaseSchedulerEnabled()) {
            return 0;
        }
        return workerService.recoverExpiredLeases(OffsetDateTime.now());
    }
}
