package com.infraxen.cloud.messaging;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CloudDiscoveryRabbitConfigTest {

    private final CloudDiscoveryRabbitConfig config = new CloudDiscoveryRabbitConfig();

    @Test
    void queuesAndDeadLetterExchangeAreDurableAndWired() {
        Queue mainQueue = config.cloudDiscoveryQueue();
        Queue dlq = config.cloudDiscoveryDeadLetterQueue();
        DirectExchange dlx = config.cloudDiscoveryDeadLetterExchange();
        Binding binding = config.cloudDiscoveryDeadLetterBinding(dlq, dlx);

        assertEquals(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, mainQueue.getName());
        assertTrue(mainQueue.isDurable());
        assertEquals(CloudDiscoveryRabbitConfig.DISCOVERY_DLX,
                mainQueue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ_ROUTING_KEY,
                mainQueue.getArguments().get("x-dead-letter-routing-key"));

        assertEquals(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, dlq.getName());
        assertTrue(dlq.isDurable());
        assertEquals(CloudDiscoveryRabbitConfig.DISCOVERY_DLX, dlx.getName());
        assertTrue(dlx.isDurable());
        assertEquals(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, binding.getDestination());
    }

    @Test
    void retryAdvice_doesNotRetryAmqpRejectAndDontRequeueException() throws Throwable {
        ConnectionFactory connectionFactory = Mockito.mock(ConnectionFactory.class);
        CloudDiscoveryMessageRecoverer recoverer = Mockito.mock(CloudDiscoveryMessageRecoverer.class);

        SimpleRabbitListenerContainerFactory factory =
                config.cloudDiscoveryListenerFactory(connectionFactory, recoverer);

        var adviceChain = factory.getAdviceChain();
        assertNotNull(adviceChain);
        assertEquals(1, adviceChain.length);
        MethodInterceptor retryAdvice = (MethodInterceptor) adviceChain[0];

        AtomicInteger nonRetryableAttempts = new AtomicInteger(0);
        Message amqpMessage = new Message("{}".getBytes(), new MessageProperties());

        MethodInvocation nonRetryableInvocation = invocationWith(amqpMessage, () -> {
            nonRetryableAttempts.incrementAndGet();
            throw new AmqpRejectAndDontRequeueException("Invalid job");
        });

        assertDoesNotThrow(() -> retryAdvice.invoke(nonRetryableInvocation));
        assertEquals(1, nonRetryableAttempts.get());
        Mockito.verify(recoverer, Mockito.times(1))
                .recover(Mockito.eq(amqpMessage), Mockito.any(Throwable.class));
    }

    private MethodInvocation invocationWith(Message message, RunnableThrowing action) {
        return new MethodInvocation() {
            @Override
            public Object proceed() throws Throwable {
                action.run();
                return null;
            }

            @Override
            public Object[] getArguments() {
                return new Object[]{null, message};
            }

            @Override
            public Method getMethod() {
                return null;
            }

            @Override
            public AccessibleObject getStaticPart() {
                return null;
            }

            @Override
            public Object getThis() {
                return this;
            }
        };
    }

    @FunctionalInterface
    private interface RunnableThrowing {
        void run() throws Throwable;
    }
}
