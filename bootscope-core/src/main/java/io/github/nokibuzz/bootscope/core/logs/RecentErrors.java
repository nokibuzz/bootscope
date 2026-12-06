package io.github.nokibuzz.bootscope.core.logs;

import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Groups ERROR and WARN events from the log tail by signature: level, logger and root exception
 * (or the message with numbers and ids replaced). One group = one problem, however often it repeats.
 */
public final class RecentErrors {

    private static final Pattern EXCEPTION_LINE = Pattern.compile(
            "^(?:Caused by:\\s*)?([a-zA-Z_$][\\w$]*(?:\\.[a-zA-Z_$][\\w$]*)*(?:Exception|Error|Throwable|Failure)[\\w$]*)(?::\\s*(.*))?$");
    private static final Pattern FRAME = Pattern.compile("^\\s+at\\s+([\\w$.]+)\\.([\\w$<>]+)\\((.*)\\)$");
    private static final List<String> FRAMEWORK = List.of("java.", "javax.", "jdk.", "sun.", "jakarta.",
            "org.springframework.", "org.apache.", "io.micrometer.", "ch.qos.", "org.slf4j.", "com.zaxxer.",
            "org.hibernate.", "org.postgresql.", "org.flywaydb.", "tools.jackson.", "com.fasterxml.");

    private final Masker masker;

    public RecentErrors(Masker masker) {
        this.masker = masker;
    }

    /** One group of similar events. */
    public record Group(String signature, String level, String logger, String exception, int count,
                        String firstSeen, String lastSeen, String sample, String rootMessage, String at) {
    }

    public ToolResult summarize(String target, String logTail, boolean partialFirstLine, Instant now, Duration window,
                                int limit, int sourceBytes, long totalLogBytes) {
        List<LogEntry> all = LogParser.parse(logTail, partialFirstLine);
        Instant since = now.minus(window);
        List<LogEntry> problems = all.stream()
                .filter(e -> e.level().equals("ERROR") || e.level().equals("WARN") || e.level().equals("FATAL"))
                .toList();
        List<LogEntry> inWindow = problems.stream().filter(e -> e.time() == null || !e.time().isBefore(since)).toList();

        Map<String, List<LogEntry>> bySig = new LinkedHashMap<>();
        for (LogEntry e : inWindow) {
            bySig.computeIfAbsent(signature(e), k -> new ArrayList<>()).add(e);
        }
        List<Group> groups = bySig.entrySet().stream()
                .map(en -> toGroup(en.getKey(), en.getValue(), now))
                .sorted(Comparator.comparing((Group g) -> g.level().equals("WARN"))
                        .thenComparing(Comparator.comparingInt(Group::count).reversed()))
                .toList();

        long errors = inWindow.stream().filter(e -> !e.level().equals("WARN")).count();
        long warns = inWindow.size() - errors;
        String scope = "last " + window.toMinutes() + " min";
        String verdict;
        if (all.isEmpty()) {
            verdict = "No log events could be parsed. The log may use a custom pattern Bootscope does not recognize.";
        } else if (inWindow.isEmpty()) {
            verdict = "No ERROR or WARN events in the " + scope + (problems.isEmpty() ? "." :
                    " (" + problems.size() + " older ones exist in the log tail).");
        } else {
            Group top = groups.get(0);
            verdict = errors + " ERROR and " + warns + " WARN events in the " + scope + ", " + groups.size()
                    + " distinct signature(s). Most frequent: " + top.count() + "x " + top.signature() + ".";
        }
        ToolResult r = ToolResult.of("recent_errors", target, Text.inline(verdict, 400)).sourceBytes(sourceBytes);
        int masked = 0;
        for (Group g : groups.subList(0, Math.min(limit, groups.size()))) {
            Masker.Scrubbed sample = masker.scrub(g.sample());
            Masker.Scrubbed root = masker.scrub(g.rootMessage());
            masked += sample.masked() + root.masked();
            r.line(g.count() + "x " + g.level() + " " + g.signature());
            r.line("   first " + g.firstSeen() + ", last " + g.lastSeen() + (g.at().isEmpty() ? "" : ", at " + g.at()));
            r.line("   sample: " + Text.inline(sample.text(), 200)
                    + (root.text().isEmpty() ? "" : " | root cause: " + Text.inline(root.text(), 160)));
        }
        if (groups.size() > limit) {
            r.line("… " + (groups.size() - limit) + " more signature(s). Raise limit to see them.");
        }
        if (masked > 0) {
            r.line("(" + masked + " secret-looking value(s) masked)");
        }
        if (totalLogBytes > sourceBytes) {
            r.line("Read the last " + sourceBytes / 1024 + " KiB of a " + totalLogBytes / 1024 + " KiB log file.");
        }
        return r;
    }

    private Group toGroup(String sig, List<LogEntry> entries, Instant now) {
        LogEntry first = entries.get(0);
        LogEntry last = entries.get(entries.size() - 1);
        String[] ex = rootException(first);
        return new Group(sig, first.level(), first.logger(), ex[0], entries.size(), when(first, now), when(last, now),
                last.message(), ex[1], appFrame(first));
    }

    /** UTC time plus age, so the agent can tell an ongoing problem from an old one, whatever the app's time zone. */
    static String when(LogEntry e, Instant now) {
        if (e.time() == null) {
            return e.timeText();
        }
        String utc = UTC_TIME.format(e.time());
        long s = Math.max(0, Duration.between(e.time(), now).getSeconds());
        String age = s < 120 ? s + "s ago" : s < 7200 ? (s / 60) + "m ago" : (s / 3600) + "h ago";
        return utc + " (" + age + ")";
    }

    private static final java.time.format.DateTimeFormatter UTC_TIME =
            java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss'Z'").withZone(java.time.ZoneOffset.UTC);

    static String signature(LogEntry e) {
        String[] ex = rootException(e);
        String what = ex[0].isEmpty() ? normalize(e.message()) : ex[0];
        return Text.inline(shortLogger(e.logger()) + ": " + what, 160);
    }

    /** {@code [exceptionClass, message]} of the deepest "Caused by", or of the first exception line. */
    static String[] rootException(LogEntry e) {
        String cls = "";
        String msg = "";
        for (String line : e.extra()) {
            Matcher m = EXCEPTION_LINE.matcher(line.trim());
            if (m.matches() && (cls.isEmpty() || line.trim().startsWith("Caused by"))) {
                cls = m.group(1);
                msg = m.group(2) == null ? "" : m.group(2);
            }
        }
        return new String[] {cls, msg};
    }

    static String appFrame(LogEntry e) {
        for (String line : e.extra()) {
            Matcher m = FRAME.matcher(line);
            if (m.matches() && FRAMEWORK.stream().noneMatch(p -> m.group(1).startsWith(p))) {
                return m.group(1) + "." + m.group(2) + "(" + m.group(3) + ")";
            }
        }
        return "";
    }

    /** Replaces the parts of a message that change per event, so repeats group together. */
    static String normalize(String message) {
        // Any token that contains a digit is an id, a count or a time: order 74280c55, sku-404, 5 ms.
        return message
                .replaceAll("'[^']*'", "'…'")
                .replaceAll("[\\w.:/-]*\\d[\\w.:/-]*", "<x>");
    }

    private static String shortLogger(String logger) {
        String[] parts = logger.split("\\.");
        return parts.length == 0 ? logger : parts[parts.length - 1];
    }

    static Duration age(Instant now, Instant then) {
        return then == null ? Duration.ZERO : Duration.between(then, now);
    }
}
