package io.github.nokibuzz.bootscope.core.logs;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Spring Boot's default file log format:
 * {@code 2026-12-06T01:37:00.123+01:00 ERROR 4242 --- [app] [thread] logger : message}. Lines that
 * do not start with a timestamp belong to the previous event (stack traces).
 */
final class LogParser {

    private static final Pattern HEADER = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:[.,]\\d{1,9})?(?:Z|[+-]\\d{2}:?\\d{2})?)\\s+"
                    + "(TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\s+(.*?)\\s:\\s(.*)$");

    private LogParser() {
    }

    static List<LogEntry> parse(String text, boolean dropFirstLine) {
        List<LogEntry> out = new ArrayList<>();
        String[] lines = text.split("\\r?\\n");
        int start = dropFirstLine && lines.length > 0 ? 1 : 0;
        LogEntry current = null;
        List<String> extra = null;
        for (int i = start; i < lines.length; i++) {
            String line = lines[i];
            Matcher m = HEADER.matcher(line);
            if (m.matches()) {
                if (current != null) {
                    out.add(withExtra(current, extra));
                }
                String middle = m.group(3).trim();
                String logger = middle.isEmpty() ? "" : middle.substring(middle.lastIndexOf(' ') + 1);
                current = new LogEntry(parseTime(m.group(1)), m.group(1), m.group(2), logger, m.group(4), List.of());
                extra = new ArrayList<>();
            } else if (current != null && !line.isBlank() && extra.size() < 200) {
                extra.add(line);
            }
        }
        if (current != null) {
            out.add(withExtra(current, extra));
        }
        return out;
    }

    private static LogEntry withExtra(LogEntry e, List<String> extra) {
        return new LogEntry(e.time(), e.timeText(), e.level(), e.logger(), e.message(), List.copyOf(extra));
    }

    private static Instant parseTime(String text) {
        try {
            return OffsetDateTime.parse(text.replace(' ', 'T').replace(',', '.')).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
