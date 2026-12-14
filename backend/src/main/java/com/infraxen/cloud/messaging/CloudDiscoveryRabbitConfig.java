package com.infraxen.cloud.messaging;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
@EnableRabbit
public class CloudDiscoveryRabbitConfig {

    public static final String DISCOVERY_QUEUE =
            "infraxen.cloud.discovery.queue";
    public static final String DISCOVERY_DLX =
            "infraxen.cloud.discovery.dlx";
    public static final String DISCOVERY_DLQ =
            "infraxen.cloud.discovery.dlq";
    public static final String DISCOVERY_DLQ_ROUTING_KEY =
            "infraxen.cloud.discovery.dlq";

    @Bean
    public DirectExchange cloudDiscoveryDeadLetterExchange() {
        return new DirectExchange(DISCOVERY_DLX, true, false);
    }

    @Bean
    public Queue cloudDiscoveryDeadLetterQueue() {
        return QueueBuilder
                .durable(DISCOVERY_DLQ)
                .build();
    }

    @Bean
    public Binding cloudDiscoveryDeadLetterBinding(
            Queue cloudDiscoveryDeadLetterQueue,
            DirectExchange cloudDiscoveryDeadLetterExchange) {
        return BindingBuilder
                .bind(cloudDiscoveryDeadLetterQueue)
                .to(cloudDiscoveryDeadLetterExchange)
                .with(DISCOVERY_DLQ_ROUTING_KEY);
    }

    @Bean
    public Queue cloudDiscoveryQueue() {
        return QueueBuilder
                .durable(DISCOVERY_QUEUE)
                .deadLetterExchange(DISCOVERY_DLX)
                .deadLetterRoutingKey(DISCOVERY_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public SimpleRabbitListenerContainerFactory cloudDiscoveryListenerFactory(
            ConnectionFactory connectionFactory,
            CloudDiscoveryMessageRecoverer cloudDiscoveryMessageRecoverer) {

        SimpleRabbitListenerContainerFactory factory =
                new SimpleRabbitListenerContainerFactory();

        factory.setConnectionFactory(connectionFactory);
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
                        .recoverer(cloudDiscoveryMessageRecoverer)
                        .build()
        );

        return factory;
    }
}
