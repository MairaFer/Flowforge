package dev.flowforge.worker;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
class ExecutionConsumer {
    private static final Logger LOG = LoggerFactory.getLogger(ExecutionConsumer.class);
    private final ExecutionRunner runner;

    ExecutionConsumer(ExecutionRunner runner) {
        this.runner = runner;
    }

    @RabbitListener(queues = ExecutionQueue.QUEUE)
    public void consume(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        UUID id;
        String node;
        int attempt;
        try {
            if (message.getBody().length < 36 || message.getBody().length > 139) {
                throw new IllegalArgumentException("Invalid message length");
            }
            String address = new String(message.getBody(), StandardCharsets.UTF_8);
            String[] parts = address.split("/", -1);
            if (parts.length > 3 || parts[0].length() != 36
                || (parts.length >= 2 && !parts[1].matches("[A-Za-z0-9_-]{1,100}"))
                || (parts.length == 3 && !parts[2].matches("[1-5]"))) {
                throw new IllegalArgumentException("Invalid execution address");
            }
            id = UUID.fromString(parts[0]);
            node = parts.length >= 2 ? parts[1] : null;
            attempt = parts.length == 3 ? Integer.parseInt(parts[2]) : 1;
        } catch (IllegalArgumentException exception) {
            channel.basicReject(deliveryTag, false);
            return;
        }

        try {
            if (node == null) runner.run(id);
            else runner.runNode(id, node, attempt);
        } catch (RuntimeException exception) {
            LOG.warn("Execution transaction failed for {}; the outbox will retry it", id);
            channel.basicReject(deliveryTag, false);
            return;
        }
        // The transactional runner has committed before delivery is acknowledged.
        channel.basicAck(deliveryTag, false);
    }
}
