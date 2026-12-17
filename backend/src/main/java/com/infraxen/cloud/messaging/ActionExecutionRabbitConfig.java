package com.infraxen.cloud.messaging;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class ActionExecutionRabbitConfig {

    public static final String EXECUTION_EXCHANGE =
            "infraxen.cloud.action.execution.exchange";
    public static final String EXECUTION_QUEUE =
            "infraxen.cloud.action.execution.queue";
    public static final String EXECUTION_ROUTING_KEY =
            "infraxen.cloud.action.execution.run";

    public static final String EXECUTION_DLX =
            "infraxen.cloud.action.execution.dlx";
    public static final String EXECUTION_DLQ =
            "infraxen.cloud.action.execution.dlq";
    public static final String EXECUTION_DLQ_ROUTING_KEY =
            "infraxen.cloud.action.execution.dlq";

    @Bean
    public DirectExchange actionExecutionExchange() {
        return new DirectExchange(EXECUTION_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange actionExecutionDeadLetterExchange() {
        return new DirectExchange(EXECUTION_DLX, true, false);
    }

    @Bean
    public Queue actionExecutionDeadLetterQueue() {
        return QueueBuilder
                .durable(EXECUTION_DLQ)
                .build();
    }

    @Bean
    public Binding actionExecutionDeadLetterBinding(
            Queue actionExecutionDeadLetterQueue,
            DirectExchange actionExecutionDeadLetterExchange) {
        return BindingBuilder
                .bind(actionExecutionDeadLetterQueue)
                .to(actionExecutionDeadLetterExchange)
                .with(EXECUTION_DLQ_ROUTING_KEY);
    }

    @Bean
    public Queue actionExecutionQueue() {
        return QueueBuilder
                .durable(EXECUTION_QUEUE)
                .deadLetterExchange(EXECUTION_DLX)
                .deadLetterRoutingKey(EXECUTION_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding actionExecutionBinding(
            Queue actionExecutionQueue,
            DirectExchange actionExecutionExchange) {
        return BindingBuilder
                .bind(actionExecutionQueue)
                .to(actionExecutionExchange)
                .with(EXECUTION_ROUTING_KEY);
    }

    @Bean
    public SimpleRabbitListenerContainerFactory actionExecutionListenerFactory(
            ConnectionFactory connectionFactory,
            RejectAndDontRequeueRecoverer actionExecutionRejectRecoverer) {

        SimpleRabbitListenerContainerFactory factory =
                new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAcknowledgeMode(AcknowledgeMode.AUTO);
        factory.setDefaultRequeueRejected(false);
        factory.setMissingQueuesFatal(false);
        factory.setRecoveryInterval(5000L);
        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .configureRetryPolicy(policy -> policy
                                .maxRetries(2)
                                .delay(Duration.ofMillis(1000L))
                                .multiplier(2.0)
                                .maxDelay(Duration.ofMillis(4000L))
                                .excludes(AmqpRejectAndDontRequeueException.class)
                        )
                        .recoverer(actionExecutionRejectRecoverer)
                        .build()
        );
        return factory;
    }

    @Bean
    public RejectAndDontRequeueRecoverer actionExecutionRejectRecoverer() {
        return new RejectAndDontRequeueRecoverer();
    }
}
