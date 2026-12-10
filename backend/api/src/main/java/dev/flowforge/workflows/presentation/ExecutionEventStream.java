package dev.flowforge.workflows.presentation;

import dev.flowforge.auth.application.SessionService;
import dev.flowforge.workflows.application.WorkflowService;
import dev.flowforge.workflows.application.WorkflowService.Progress;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
class ExecutionEventStream {
    private final WorkflowService workflows;
    private final SessionService sessions;
    private final Semaphore capacity = new Semaphore(64);
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(4,
        Thread.ofPlatform().name("execution-sse-", 0).daemon().factory());

    ExecutionEventStream(WorkflowService workflows, SessionService sessions) {
        this.workflows = workflows;
        this.sessions = sessions;
        scheduler.setRemoveOnCancelPolicy(true);
    }

    SseEmitter open(UUID workflow, UUID execution, Jwt principal) {
        UUID actor = UUID.fromString(principal.getSubject());
        UUID session = UUID.fromString(principal.getClaimAsString("sid"));
        workflows.executionProgress(workflow, actor, execution);
        if (!capacity.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Execution stream capacity reached");
        }
        SseEmitter emitter = new SseEmitter(25_000L);
        Subscription stream = new Subscription(emitter, workflow, execution, actor, session, principal.getExpiresAt());
        emitter.onCompletion(stream::close);
        emitter.onTimeout(stream::complete);
        emitter.onError(error -> stream.close());
        try {
            stream.attach(scheduler.scheduleWithFixedDelay(stream::tick, 0, 1, TimeUnit.SECONDS));
        } catch (RejectedExecutionException exception) {
            stream.close();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Execution stream unavailable");
        }
        return emitter;
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    private final class Subscription {
        private final SseEmitter emitter;
        private final UUID workflow;
        private final UUID execution;
        private final UUID actor;
        private final UUID session;
        private final Instant expiresAt;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicReference<ScheduledFuture<?>> task = new AtomicReference<>();
        private Progress sent;
        private int quietTicks;

        private Subscription(SseEmitter emitter, UUID workflow, UUID execution, UUID actor, UUID session,
                             Instant expiresAt) {
            this.emitter = emitter;
            this.workflow = workflow;
            this.execution = execution;
            this.actor = actor;
            this.session = session;
            this.expiresAt = expiresAt;
        }

        void attach(ScheduledFuture<?> scheduled) {
            task.set(scheduled);
            if (closed.get()) {
                scheduled.cancel(false);
            }
        }

        void tick() {
            if (closed.get()) {
                return;
            }
            try {
                if (expiresAt == null || !expiresAt.isAfter(Instant.now()) || !sessions.isActive(actor, session)) {
                    complete();
                    return;
                }
                Progress current = workflows.executionProgress(workflow, actor, execution);
                if (!current.equals(sent)) {
                    emitter.send(SseEmitter.event().name("progress").data(current, MediaType.APPLICATION_JSON));
                    sent = current;
                    quietTicks = 0;
                } else if (++quietTicks >= 8) {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                    quietTicks = 0;
                }
                if (current.terminal()) {
                    complete();
                }
            } catch (IOException exception) {
                // The servlet container completes the failed response.
                close();
            } catch (RuntimeException exception) {
                complete();
            }
        }

        void complete() {
            if (close()) {
                emitter.complete();
            }
        }

        boolean close() {
            if (!closed.compareAndSet(false, true)) {
                return false;
            }
            ScheduledFuture<?> scheduled = task.get();
            if (scheduled != null) {
                scheduled.cancel(false);
            }
            capacity.release();
            return true;
        }
    }
}
