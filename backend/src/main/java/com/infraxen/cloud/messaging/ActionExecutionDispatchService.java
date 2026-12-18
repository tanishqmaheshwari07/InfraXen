package com.infraxen.cloud.messaging;

import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.SensitiveDataSanitizer;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.service.impl.ActionExecutionAuditService;
import com.infraxen.common.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Reliable transactional outbox dispatcher for persisted QUEUED action executions.
 * Requires mandatory RabbitMQ publisher confirmations (ACK without broker return)
 * before marking a row {@code PUBLISHED}, supports bounded exponential backoff on
 * NACK/return/timeout/connection errors, and isolates each batch item in {@code REQUIRES_NEW}.
 */
@Service
public class ActionExecutionDispatchService {

    private static final Logger log = LoggerFactory.getLogger(ActionExecutionDispatchService.class);

    public static final int MAX_DISPATCH_ATTEMPTS = 5;
    private static final long BASE_BACKOFF_SECONDS = 30L;
    private static final long DEFAULT_CONFIRM_TIMEOUT_MS = 5000L;

    private static final String DISPATCH_PENDING = "PENDING";
    private static final String DISPATCH_PUBLISHED = "PUBLISHED";
    private static final String DISPATCH_FAILED = "FAILED";
    private static final String DISPATCH_TERMINAL_FAILED = "TERMINAL_FAILED";

    private final InfrastructureActionExecutionRepository executionRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final ActionExecutionAuditService auditService;
    private final PlatformTransactionManager transactionManager;
    private final long confirmTimeoutMillis;

    public ActionExecutionDispatchService(
            InfrastructureActionExecutionRepository executionRepository,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper) {
        this(executionRepository, rabbitTemplate, objectMapper, null, null, Duration.ofMillis(DEFAULT_CONFIRM_TIMEOUT_MS));
    }

    public ActionExecutionDispatchService(
            InfrastructureActionExecutionRepository executionRepository,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            ActionExecutionAuditService auditService) {
        this(executionRepository, rabbitTemplate, objectMapper, auditService, null, Duration.ofMillis(DEFAULT_CONFIRM_TIMEOUT_MS));
    }

    public ActionExecutionDispatchService(
            InfrastructureActionExecutionRepository executionRepository,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            ActionExecutionAuditService auditService,
            PlatformTransactionManager transactionManager) {
        this(executionRepository, rabbitTemplate, objectMapper, auditService, transactionManager, Duration.ofMillis(DEFAULT_CONFIRM_TIMEOUT_MS));
    }

    @Autowired
    public ActionExecutionDispatchService(
            InfrastructureActionExecutionRepository executionRepository,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            ActionExecutionAuditService auditService,
            PlatformTransactionManager transactionManager,
            @Value("${infraxen.actions.execution.dispatch.confirm-timeout:5s}") Duration confirmTimeout) {
        this.executionRepository = executionRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.transactionManager = transactionManager;
        this.confirmTimeoutMillis = (confirmTimeout != null && !confirmTimeout.isNegative() && !confirmTimeout.isZero())
                ? confirmTimeout.toMillis()
                : DEFAULT_CONFIRM_TIMEOUT_MS;
    }

    public boolean dispatchPendingExecution(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId) {
        return dispatchPendingExecutionToTarget(
                organizationId,
                cloudConnectionId,
                executionId,
                ActionExecutionRabbitConfig.EXECUTION_EXCHANGE,
                ActionExecutionRabbitConfig.EXECUTION_ROUTING_KEY);
    }

    boolean dispatchPendingExecutionToTarget(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String exchange,
            String routingKey) {
        if (transactionManager != null) {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            return Boolean.TRUE.equals(tx.execute(status ->
                    dispatchPendingExecutionInTransaction(organizationId, cloudConnectionId, executionId, exchange, routingKey)));
        }
        return dispatchPendingExecutionInTransaction(organizationId, cloudConnectionId, executionId, exchange, routingKey);
    }

    private boolean dispatchPendingExecutionInTransaction(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String exchange,
            String routingKey) {

        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.QUEUED) {
            return false;
        }
        if (DISPATCH_PUBLISHED.equals(execution.getDispatchStatus())
                || DISPATCH_TERMINAL_FAILED.equals(execution.getDispatchStatus())) {
            return false;
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (execution.getNextDispatchAttemptAt() != null
                && execution.getNextDispatchAttemptAt().isAfter(now)) {
            return false;
        }

        ActionExecutionJobMessage payload = ActionExecutionJobMessage.of(
                execution.getId(),
                execution.getOrganizationId(),
                execution.getCloudConnectionId()
        );

        String previousDispatchStatus = execution.getDispatchStatus() != null
                ? execution.getDispatchStatus()
                : DISPATCH_PENDING;
        int nextAttemptNumber = execution.getDispatchAttemptCount() + 1;
        String correlationId = "exec:" + execution.getId() + ":attempt:" + nextAttemptNumber
                + ":" + UUID.randomUUID().toString().substring(0, 8);

        try {
            String json = objectMapper.writeValueAsString(payload);
            CorrelationData correlationData = new CorrelationData(correlationId);

            rabbitTemplate.convertAndSend(
                    exchange,
                    routingKey,
                    json,
                    message -> {
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        message.getMessageProperties().setContentType("application/json");
                        message.getMessageProperties().setCorrelationId(correlationId);
                        return message;
                    },
                    correlationData
            );

            awaitAndVerifyConfirmation(correlationData);

            execution.setDispatchAttemptCount(nextAttemptNumber);
            execution.setDispatchStatus(DISPATCH_PUBLISHED);
            execution.setDispatchedAt(now);
            execution.setNextDispatchAttemptAt(null);
            execution.setLastDispatchError(null);
            executionRepository.save(execution);
            if (auditService != null) {
                auditService.recordExecutionEvent(
                        execution.getOrganizationId(),
                        execution.getActionRequestId(),
                        execution.getId(),
                        null,
                        "SYSTEM_DISPATCHER",
                        InfrastructureActionAuditEventType.EXECUTION_DISPATCHED,
                        previousDispatchStatus,
                        DISPATCH_PUBLISHED,
                        Map.of(
                                "attemptCount", execution.getDispatchAttemptCount(),
                                "correlationId", correlationId
                        ),
                        "exec:" + execution.getId() + ":DISPATCHED"
                );
            }
            return true;
        } catch (Exception ex) {
            String errorCode = resolveDispatchErrorCode(ex);
            String safeErrorDetail = SensitiveDataSanitizer.sanitizeText(ex.getMessage(), 200);
            int attempts = nextAttemptNumber;
            execution.setDispatchAttemptCount(attempts);
            execution.setLastDispatchError(truncateErrorCode(errorCode, 120));

            if (attempts >= MAX_DISPATCH_ATTEMPTS) {
                execution.setDispatchStatus(DISPATCH_TERMINAL_FAILED);
                execution.setNextDispatchAttemptAt(null);
                log.error(
                        "Outbox dispatch exhausted retries executionId={} organizationId={} connectionId={} attempts={} error={} detail={}",
                        executionId,
                        organizationId,
                        cloudConnectionId,
                        attempts,
                        errorCode,
                        SensitiveDataSanitizer.sanitizeForLog(safeErrorDetail, 160)
                );
                executionRepository.save(execution);
                if (auditService != null) {
                    Map<String, Object> auditDetails = new LinkedHashMap<>();
                    auditDetails.put("dispatchAttemptCount", attempts);
                    auditDetails.put("errorType", errorCode);
                    auditDetails.put("correlationId", correlationId);
                    if (safeErrorDetail != null) {
                        auditDetails.put("errorDetail", safeErrorDetail);
                    }
                    auditService.recordExecutionEvent(
                            execution.getOrganizationId(),
                            execution.getActionRequestId(),
                            execution.getId(),
                            null,
                            "SYSTEM_DISPATCHER",
                            InfrastructureActionAuditEventType.EXECUTION_DISPATCH_TERMINAL_FAILED,
                            previousDispatchStatus,
                            DISPATCH_TERMINAL_FAILED,
                            auditDetails,
                            "exec:" + execution.getId() + ":DISPATCH_TERMINAL_FAILED"
                    );
                }
            } else {
                long backoffSeconds = BASE_BACKOFF_SECONDS * (1L << Math.min(4, attempts - 1));
                execution.setDispatchStatus(DISPATCH_FAILED);
                execution.setNextDispatchAttemptAt(now.plusSeconds(backoffSeconds));
                log.warn(
                        "Outbox dispatch unconfirmed executionId={} organizationId={} connectionId={} attempt={} nextRetrySeconds={} error={} detail={}",
                        executionId,
                        organizationId,
                        cloudConnectionId,
                        attempts,
                        backoffSeconds,
                        errorCode,
                        SensitiveDataSanitizer.sanitizeForLog(safeErrorDetail, 160)
                );
                executionRepository.save(execution);
                if (auditService != null) {
                    Map<String, Object> auditDetails = new LinkedHashMap<>();
                    auditDetails.put("dispatchAttemptCount", attempts);
                    auditDetails.put("backoffSeconds", backoffSeconds);
                    auditDetails.put("errorType", errorCode);
                    auditDetails.put("correlationId", correlationId);
                    if (safeErrorDetail != null) {
                        auditDetails.put("errorDetail", safeErrorDetail);
                    }
                    auditService.recordExecutionEvent(
                            execution.getOrganizationId(),
                            execution.getActionRequestId(),
                            execution.getId(),
                            null,
                            "SYSTEM_DISPATCHER",
                            InfrastructureActionAuditEventType.EXECUTION_DISPATCH_RETRY_SCHEDULED,
                            previousDispatchStatus,
                            DISPATCH_FAILED,
                            auditDetails,
                            "exec:" + execution.getId() + ":DISPATCH_RETRY:" + attempts
                    );
                }
            }
            return false;
        }
    }

    private void awaitAndVerifyConfirmation(CorrelationData correlationData) {
        CorrelationData.Confirm confirm;
        try {
            confirm = correlationData.getFuture().get(confirmTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new UnconfirmedDispatchException(
                    "CONFIRMATION_INTERRUPTED",
                    "Interrupted while awaiting RabbitMQ publisher confirmation",
                    ex);
        } catch (TimeoutException ex) {
            throw new UnconfirmedDispatchException(
                    "CONFIRMATION_TIMEOUT",
                    "Timed out after " + confirmTimeoutMillis + "ms awaiting RabbitMQ publisher confirmation",
                    ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            throw new UnconfirmedDispatchException(
                    "CONFIRMATION_FAILED",
                    "RabbitMQ publisher confirmation failed: " + cause.getClass().getSimpleName(),
                    cause);
        }

        ReturnedMessage returned = correlationData.getReturned();
        if (returned != null) {
            String safeReply = SensitiveDataSanitizer.sanitizeText(returned.getReplyText(), 120);
            throw new UnconfirmedDispatchException(
                    "MESSAGE_RETURNED_UNROUTABLE",
                    "RabbitMQ returned unroutable execution message replyCode=" + returned.getReplyCode()
                            + (safeReply != null ? " replyText=" + safeReply : ""));
        }

        if (confirm == null) {
            throw new UnconfirmedDispatchException(
                    "CONFIRMATION_EMPTY",
                    "RabbitMQ publisher confirmation resolved to null");
        }

        if (!confirm.ack()) {
            String safeReason = SensitiveDataSanitizer.sanitizeText(confirm.reason(), 120);
            throw new UnconfirmedDispatchException(
                    "BROKER_NACK",
                    "RabbitMQ broker NACK" + (safeReason != null ? ": " + safeReason : ""));
        }

        if (correlationData.getReturned() != null) {
            ReturnedMessage lateReturn = correlationData.getReturned();
            throw new UnconfirmedDispatchException(
                    "MESSAGE_RETURNED_UNROUTABLE",
                    "RabbitMQ returned unroutable execution message replyCode=" + lateReturn.getReplyCode());
        }
    }

    private String resolveDispatchErrorCode(Exception ex) {
        if (ex instanceof UnconfirmedDispatchException ude) {
            return ude.errorCode();
        }
        String sanitizedType = SensitiveDataSanitizer.sanitizeText(ex.getClass().getSimpleName(), 80);
        return sanitizedType != null ? sanitizedType : "DISPATCH_ERROR";
    }

    private String truncateErrorCode(String code, int maxLen) {
        if (code == null || code.isBlank()) {
            return "DISPATCH_ERROR";
        }
        return code.length() <= maxLen ? code : code.substring(0, maxLen);
    }

    public int dispatchPendingOutboxBatch(int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        OffsetDateTime now = OffsetDateTime.now();
        List<InfrastructureActionExecution> recoverable = executionRepository
                .findRecoverableOutboxExecutions(
                        InfrastructureActionExecutionStatus.QUEUED,
                        List.of(DISPATCH_PENDING, DISPATCH_FAILED),
                        now,
                        PageRequest.of(0, safeLimit)
                );
        int publishedCount = 0;
        for (InfrastructureActionExecution candidate : recoverable) {
            try {
                if (dispatchPendingExecution(
                        candidate.getOrganizationId(),
                        candidate.getCloudConnectionId(),
                        candidate.getId())) {
                    publishedCount++;
                }
            } catch (Exception ex) {
                log.error(
                        "Outbox recovery batch item failed executionId={} organizationId={} connectionId={} error={}",
                        candidate.getId(),
                        candidate.getOrganizationId(),
                        candidate.getCloudConnectionId(),
                        SensitiveDataSanitizer.sanitizeThrowableSummary(ex, 160)
                );
            }
        }
        return publishedCount;
    }

    /**
     * Internal-only recovery reset for {@code DISPATCH_TERMINAL_FAILED} outbox records.
     * <p>
     * Must NEVER be exposed directly via HTTP controllers without explicit tenant-scoped
     * authorization, audit logging, and lifecycle guardrails.
     */
    @Transactional
    public void resetTerminalDispatchForRecovery(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId) {

        if (organizationId == null || cloudConnectionId == null || executionId == null) {
            throw new IllegalArgumentException("organizationId, cloudConnectionId, and executionId are required");
        }

        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.QUEUED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only QUEUED executions can be reset for outbox recovery"
            );
        }
        execution.setDispatchStatus(DISPATCH_PENDING);
        execution.setDispatchAttemptCount(0);
        execution.setNextDispatchAttemptAt(null);
        execution.setLastDispatchError(null);
        executionRepository.save(execution);
    }

    private static final class UnconfirmedDispatchException extends RuntimeException {
        private final String errorCode;

        UnconfirmedDispatchException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        UnconfirmedDispatchException(String errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
        }

        String errorCode() {
            return errorCode;
        }
    }
}
