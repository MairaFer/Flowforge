package dev.flowforge.worker;

import dev.flowforge.engine.execution.NodeExecutor;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class TimedInvocation {
    private final ThreadPoolExecutor executor;

    TimedInvocation(@Value("${spring.rabbitmq.listener.simple.concurrency:2}") int concurrency) {
        executor = new ThreadPoolExecutor(concurrency, concurrency, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(concurrency),
            Thread.ofPlatform().name("node-executor-", 0).daemon().factory());
    }

    NodeExecutor.Result execute(NodeExecutor operation, NodeExecutor.Input input, int timeoutMs) throws TimeoutException {
        var future = new FutureTask<>(() -> operation.execute(input));
        executor.execute(future);
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            executor.remove(future);
            throw exception;
        } catch (InterruptedException exception) {
            future.cancel(true);
            executor.remove(future);
            Thread.currentThread().interrupt();
            throw new CancellationException("Worker interrupted");
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            if (exception.getCause() instanceof Error failure) {
                throw failure;
            }
            throw new IllegalStateException("Node executor failed", exception.getCause());
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
