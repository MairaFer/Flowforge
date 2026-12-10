package dev.flowforge.worker;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.flowforge.engine.execution.NodeExecutor;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimedInvocationTest {
    @Test
    void interruptsAnExecutorThatExceedsItsDeadline() throws InterruptedException {
        var invocation = new TimedInvocation(1);
        var interrupted = new CountDownLatch(1);
        var never = new CountDownLatch(1);
        var input = new NodeExecutor.Input(JsonNodeFactory.instance.objectNode(), Map.of(), null);
        try {
            assertThrows(TimeoutException.class, () -> invocation.execute(ignored -> {
                try {
                    never.await();
                } catch (InterruptedException exception) {
                    interrupted.countDown();
                    Thread.currentThread().interrupt();
                }
                return NodeExecutor.Result.output("out", JsonNodeFactory.instance.nullNode());
            }, input, 500));
            assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        } finally {
            invocation.stop();
        }
    }

    @Test
    void capsExponentialDelayAndKeepsItInsideTheJitterWindow() {
        for (int index = 0; index < 20; index++) {
            int first = ExecutionRunner.retryDelay(1000, 1);
            int capped = ExecutionRunner.retryDelay(30_000, 4);
            assertTrue(first >= 500 && first <= 1000);
            assertTrue(capped >= 30_000 && capped <= 60_000);
        }
    }
}
