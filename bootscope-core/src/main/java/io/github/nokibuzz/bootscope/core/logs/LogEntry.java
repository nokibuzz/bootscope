package io.github.nokibuzz.bootscope.core.logs;

import java.time.Instant;
import java.util.List;

/** One log event: the header line plus its continuation lines (stack trace). */
record LogEntry(Instant time, String timeText, String level, String logger, String message, List<String> extra) {
}
