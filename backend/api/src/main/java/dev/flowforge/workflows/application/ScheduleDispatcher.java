package dev.flowforge.workflows.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "flowforge.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ScheduleDispatcher {
    private final ScheduleService schedules;

    ScheduleDispatcher(ScheduleService schedules) {
        this.schedules = schedules;
    }

    @Scheduled(fixedDelayString = "${flowforge.scheduling.poll-ms:1000}")
    void dispatch() {
        for (int dispatched = 0; dispatched < 10 && schedules.dispatchDue(); dispatched++) {
            // Each occurrence commits in its own transaction.
        }
    }
}
