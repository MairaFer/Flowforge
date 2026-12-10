package dev.flowforge.workflows.application;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScheduleRuleTest {
    @Test
    void computesCronInTheSelectedZoneAfterADaylightSavingChange() {
        var rule = ScheduleRule.parse(ScheduleService.Mode.CRON, null, "0 0 9 * * *", "America/New_York");
        assertEquals(Instant.parse("2025-03-09T13:00:00Z"),
            rule.nextAfter(OffsetDateTime.parse("2025-03-09T11:00:00Z")).toInstant());
    }

    @Test
    void intervalUsesElapsedTimeAcrossADaylightSavingChange() {
        var rule = ScheduleRule.parse(ScheduleService.Mode.INTERVAL, 60, null, "America/New_York");
        assertEquals(Instant.parse("2025-03-09T07:30:00Z"),
            rule.nextAfter(OffsetDateTime.parse("2025-03-09T06:30:00Z")).toInstant());
    }

    @Test
    void rejectsInvalidZonesAndSubMinuteCron() {
        assertThrows(ResponseStatusException.class, () ->
            ScheduleRule.parse(ScheduleService.Mode.CRON, null, "* * * * * *", "UTC"));
        assertThrows(ResponseStatusException.class, () ->
            ScheduleRule.parse(ScheduleService.Mode.INTERVAL, 15, null, "Unknown/Zone"));
    }
}
