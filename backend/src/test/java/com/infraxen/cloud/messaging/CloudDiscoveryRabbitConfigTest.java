package com.infraxen.cloud.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;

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
}
