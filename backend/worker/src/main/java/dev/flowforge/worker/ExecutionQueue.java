package dev.flowforge.worker;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ExecutionQueue {
    static final String EXCHANGE = "flowforge.execution";
    static final String ROUTING_KEY = "workflow.run";
    static final String NODE_ROUTING_KEY = "node.run";
    static final String QUEUE = "flowforge.workflow.run";
    private static final String DEAD_EXCHANGE = "flowforge.execution.dead";
    private static final String DEAD_QUEUE = "flowforge.workflow.dead";

    @Bean
    Declarables executionTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var dead = new DirectExchange(DEAD_EXCHANGE);
        var queue = QueueBuilder.durable(QUEUE).deadLetterExchange(DEAD_EXCHANGE)
            .deadLetterRoutingKey(ROUTING_KEY).build();
        var deadQueue = QueueBuilder.durable(DEAD_QUEUE).build();
        return new Declarables(exchange, dead, queue, deadQueue,
            BindingBuilder.bind(queue).to(exchange).with(ROUTING_KEY),
            BindingBuilder.bind(queue).to(exchange).with(NODE_ROUTING_KEY),
            BindingBuilder.bind(deadQueue).to(dead).with(ROUTING_KEY));
    }
}
