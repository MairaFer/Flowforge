package dev.flowforge.workflows.application;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.web.server.ResponseStatusException;

record ScheduleRule(ScheduleService.Mode mode, Integer intervalMinutes, String cron, ZoneId zone,
                    CronExpression expression) {
    static ScheduleRule parse(ScheduleService.Mode mode, Integer minutes, String text, String timeZone) {
        ZoneId zone;
        try {
            String identifier = timeZone.strip();
            if (!identifier.equals("UTC") && !ZoneId.getAvailableZoneIds().contains(identifier)) {
                throw invalid("Use an IANA schedule time zone");
            }
            zone = ZoneId.of(identifier);
        } catch (DateTimeException exception) {
            throw invalid("Unknown schedule time zone");
        }
        if (mode == ScheduleService.Mode.INTERVAL) {
            if (minutes == null || minutes < 1 || minutes > 525_600 || text != null) {
                throw invalid("An interval needs 1 to 525600 minutes");
            }
            return new ScheduleRule(mode, minutes, null, zone, null);
        }
        if (text == null || minutes != null || !text.strip().matches("0\\s+.+")) {
            throw invalid("CRON needs six fields and must start with a zero seconds field");
        }
        try {
            return new ScheduleRule(mode, null, text.strip(), zone, CronExpression.parse(text.strip()));
        } catch (IllegalArgumentException exception) {
            throw invalid("Invalid CRON expression");
        }
    }

    OffsetDateTime nextAfter(OffsetDateTime after) {
        ZonedDateTime local = after.atZoneSameInstant(zone);
        if (mode == ScheduleService.Mode.INTERVAL) {
            return local.plusMinutes(intervalMinutes).toOffsetDateTime();
        }
        ZonedDateTime next = expression.next(local);
        if (next == null) {
            throw invalid("CRON expression has no next occurrence");
        }
        return next.toOffsetDateTime();
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
