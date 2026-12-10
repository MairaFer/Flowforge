package dev.flowforge.worker;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class OutboxRelay {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);
    private final JdbcClient database;
    private final RabbitTemplate rabbit;

    OutboxRelay(JdbcClient database, RabbitTemplate rabbit) {
        this.database = database;
        this.rabbit = rabbit;
    }

    @Scheduled(fixedDelayString = "${flowforge.outbox.poll-ms:100}")
    @Transactional(timeout = 15)
    public void publishNext() {
        var ready = database.sql("""
            SELECT o.id, o.execution_id, o.node_id, o.attempts, t.delivery_attempt
            FROM outbox_events o LEFT JOIN node_tasks t ON t.execution_id = o.execution_id AND t.node_id = o.node_id
            WHERE o.available_at <= clock_timestamp()
            ORDER BY o.available_at, o.id LIMIT 1 FOR UPDATE OF o SKIP LOCKED
            """).query((row, index) -> new Pending(row.getLong("id"), row.getObject("execution_id", UUID.class),
                row.getString("node_id"), row.getInt("attempts"), row.getInt("delivery_attempt"))).optional();
        if (ready.isEmpty()) {
            return;
        }
        Pending event = ready.orElseThrow();
        boolean confirmed = publish(event);
        if (confirmed) {
            database.sql("""
                UPDATE outbox_events SET published_at = clock_timestamp(), attempts = 0,
                    available_at = clock_timestamp() + interval '60 seconds'
                WHERE id = :id
                """).param("id", event.id()).update();
        } else {
            int ceiling = Math.min(60, 1 << Math.min(event.attempts() + 1, 6));
            int delay = ThreadLocalRandom.current().nextInt((ceiling / 2) + 1, ceiling + 1);
            database.sql("""
                UPDATE outbox_events SET attempts = LEAST(attempts + 1, 6),
                    available_at = clock_timestamp() + (:delay * interval '1 second')
                WHERE id = :id
                """).param("delay", delay).param("id", event.id()).update();
        }
    }

    private boolean publish(Pending event) {
        var correlation = new CorrelationData(UUID.randomUUID().toString());
        String address = event.executionId().toString() + (event.nodeId() == null ? ""
            : "/" + event.nodeId() + "/" + event.deliveryAttempt());
        String route = event.nodeId() == null ? ExecutionQueue.ROUTING_KEY : ExecutionQueue.NODE_ROUTING_KEY;
        var message = MessageBuilder.withBody(address.getBytes(StandardCharsets.UTF_8))
            .setContentType("text/plain").setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
        try {
            rabbit.send(ExecutionQueue.EXCHANGE, route, message, correlation);
            var confirm = correlation.getFuture().get(4, TimeUnit.SECONDS);
            if (confirm.isAck() && correlation.getReturned() == null) {
                return true;
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (AmqpException | ExecutionException | TimeoutException exception) {
            LOG.warn("Execution dispatch deferred for {}", event.executionId());
            return false;
        }
        LOG.warn("Execution was not confirmed by the broker: {}", event.executionId());
        return false;
    }

    private record Pending(long id, UUID executionId, String nodeId, int attempts, int deliveryAttempt) {}
}
