package io.github.nokibuzz.bootscope.core.triage;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Combines the summaries of several tools into one ranked answer. An agent that calls one tool per turn
 * pays for the whole context again on every turn, so a first look that needs five calls costs about five
 * times as much as one call. Triage does that first look in one call.
 *
 * <p>The ranking is a fixed rule set (no model): a cause outranks a symptom. A deadlock, a component that
 * is DOWN or a migration that is not applied comes first. A saturated pool, a full DB pool, retained memory
 * or a stalled Kafka consumer comes next. HTTP errors and latency come last, because they are what the user
 * already sees. The answer also lists what looks normal, so the agent can rule out causes without more calls.
 */
public final class Triage {

    /** One part of the first look: the summary of one tool, or why it could not run. */
    public record Section(String area, ToolResult result, String unavailable) {
        public static Section of(String area, ToolResult result) {
            return new Section(area, result, null);
        }

        public static Section unavailable(String area, String reason) {
            return new Section(area, null, reason);
        }
    }

    record Finding(int severity, String area, String text, String confirmWith, List<String> detail) {
        Finding(int severity, String area, String text, String confirmWith) {
            this(severity, area, text, confirmWith, List.of());
        }

        Finding with(int newSeverity, String newText) {
            return new Finding(newSeverity, area, newText, confirmWith, detail);
        }
    }

    private Triage() {
    }

    static final int ERROR_FLOOD = 100;
    private static final Pattern EVENT_COUNTS = Pattern.compile("^(\\d+) ERROR and (\\d+) WARN");

    static int eventCount(String verdict) {
        Matcher m = EVENT_COUNTS.matcher(verdict);
        return m.find() ? Integer.parseInt(m.group(1)) + Integer.parseInt(m.group(2)) : 0;
    }

    /**
     * Rules that need more than one area. Each rule only moves a finding up or down and says why in the
     * text, so the agent can check the reasoning.
     */
    static List<Finding> relate(List<Finding> findings, List<Section> sections) {
        boolean threadsClean = sections.stream().anyMatch(s -> s.area().equals("threads") && s.result() != null
                && !s.result().verdict().startsWith("DEADLOCK") && !s.result().verdict().startsWith("POOL SATURATED"));
        boolean dbPoolFull = findings.stream().anyMatch(f -> f.text().startsWith("DB pool"));
        boolean dumpShowsDbCalls = sections.stream().anyMatch(s -> s.area().equals("threads") && s.result() != null
                && s.result().lines().stream().anyMatch(l -> DB_CALL.matcher(l).find()));
        // Each sample with the header of its error group, so a match can be quoted with its count and logger.
        List<String> samples = new ArrayList<>();
        sections.stream().filter(s -> s.area().equals("errors") && s.result() != null).forEach(s -> {
            String group = "";
            for (String l : s.result().lines()) {
                if (ERROR_GROUP.matcher(l).find()) {
                    group = l.trim();
                } else if (l.trim().startsWith("sample:")) {
                    samples.add(group.isEmpty() ? l.trim() : group + " | " + l.trim());
                }
            }
        });

        boolean deadlock = findings.stream().anyMatch(f -> f.text().startsWith("DEADLOCK"));
        List<Finding> out = new ArrayList<>();
        for (Finding f : findings) {
            if (f.area().equals("metrics") && f.text().startsWith("Threads:")) {
                // Triage already read the dump, so the advice to run thread_dump_summary does not apply here.
                String text = f.text().replace("; run thread_dump_summary", "");
                if (deadlock) {
                    out.add(f.with(35, text + " (a symptom: they wait for the locks of the deadlock above)"));
                } else if (threadsClean) {
                    // BLOCKED threads come and go under load. The dump read at the same time shows no deadlock and no full pool.
                    out.add(f.with(35, text + " (the thread dump shows no deadlock and no saturated pool)"));
                } else {
                    out.add(f.with(f.severity(), text));
                }
            } else if (f.area().equals("health") && dbPoolFull && f.text().toLowerCase().contains("jdbc")) {
                out.add(f.with(60, f.text() + " (likely a symptom of the full DB pool)"));
            } else if (f.area().equals("metrics") && f.text().startsWith("DB pool") && threadsClean && !dumpShowsDbCalls) {
                // The dump was read in the same call. No thread works in a DB call, so the connections are held while idle.
                out.add(new Finding(f.severity(), f.area(), f.text() + ". No thread in the dump from this call is inside a DB call, "
                        + "so the connections are held while idle: likely a leak (a connection that is never closed). "
                        + "spring.datasource.hikari.leak-detection-threshold makes Hikari log the code that took it.", "metric hikaricp.connections.usage (how long a connection stays out)", f.detail()));
            } else if (f.area().equals("metrics") && f.text().startsWith("DB pool")) {
                out.add(f.with(f.severity(), f.text() + ". Find what holds the connections: thread_dump_summary shows the "
                        + "threads inside DB calls."));
            } else if (f.area().equals("config") && sampleWithValue(f.text(), samples).isPresent()) {
                out.add(f.with(88, f.text() + ". The overridden value appears in this error: "
                        + Text.inline(sampleWithValue(f.text(), samples).get(), 220)));
            } else {
                out.add(f);
            }
        }
        return out;
    }

    private static final Pattern DB_CALL = Pattern.compile("(?i)jdbc|hikari|postgresql|PgConnection|SocketInputStream|NioSocketImpl");
    private static final Pattern PACKAGE = Pattern.compile("\\b(?:[a-z_][\\w]*\\.)+(?=[A-Z])");

    /** "io.github.x.InventoryService$PriceLock" becomes "InventoryService$PriceLock". Keeps lines short. */
    static String shortClassNames(String line) {
        return PACKAGE.matcher(line).replaceAll("");
    }

    private static final Pattern OVERRIDE_VALUE = Pattern.compile(" = \"([^\"]{1,80})\" from ");

    private static final Pattern ERROR_GROUP = Pattern.compile("^\\d+x (ERROR|WARN) ");

    /** The first error sample that contains the overridden value as a whole token, with its group header. */
    static Optional<String> sampleWithValue(String overrideText, List<String> samples) {
        Matcher m = OVERRIDE_VALUE.matcher(overrideText);
        if (!m.find() || m.group(1).equals("******")) {
            return Optional.empty();
        }
        Pattern token = Pattern.compile("(?<![\\w.-])" + Pattern.quote(m.group(1)) + "(?![\\w.-])");
        return samples.stream()
                .filter(sample -> token.matcher(sample.substring(Math.max(0, sample.indexOf("sample:")))).find())
                .findFirst();
    }

    public static ToolResult combine(String target, List<Section> sections) {
        List<Finding> findings = new ArrayList<>();
        List<String> normal = new ArrayList<>();
        List<String> unavailable = new ArrayList<>();
        List<String> references = new ArrayList<>();
        List<String> context = new ArrayList<>();
        int sourceBytes = 0;

        for (Section s : sections) {
            if (s.result() == null) {
                unavailable.add(s.area() + " (" + Text.inline(s.unavailable(), 160) + ")");
                continue;
            }
            ToolResult r = s.result();
            sourceBytes += r.sourceBytes();
            references.addAll(r.references());
            switch (s.area()) {
                case "health" -> health(r, findings, normal);
                case "metrics" -> metrics(r, findings, normal);
                case "threads" -> threads(r, findings, normal);
                case "errors" -> errors(r, findings, normal);
                case "migrations" -> migrations(r, findings, normal);
                case "config" -> config(r, findings, normal, context);
                default -> normal.add(s.area());
            }
        }

        findings = relate(findings, sections);
        findings.sort(Comparator.comparingInt(Finding::severity).reversed());
        int checked = sections.size() - unavailable.size();
        String verdict = checked == 0
                ? "Bootscope could not read any area of the target. This says nothing about the app's health. "
                + "If every area timed out, the app may be overloaded, frozen (for example by GC) or down."
                : findings.isEmpty()
                ? "Nothing looks wrong in the " + checked + " of " + sections.size() + " areas that Bootscope could read."
                + (unavailable.isEmpty() ? "" : " Read 'Could not check' before you rule out the app.")
                : findings.size() + " finding(s). Most likely cause first: [" + findings.get(0).area() + "] "
                + Text.inline(findings.get(0).text(), 300);

        ToolResult out = ToolResult.of("triage", target, verdict).sourceBytes(sourceBytes);
        if (!findings.isEmpty()) {
            out.line("Findings, cause before symptom:");
            int i = 1;
            for (Finding f : findings) {
                out.line(i++ + ". [" + f.area() + "] " + Text.inline(f.text(), 400));
                f.detail().forEach(d -> out.line("   " + Text.inline(d, 300)));
            }
        }
        if (!normal.isEmpty()) {
            out.line("Looks normal: " + String.join("; ", normal) + ".");
        }
        context.forEach(out::line);
        if (!unavailable.isEmpty()) {
            out.line("Could not check: " + String.join("; ", unavailable) + ".");
        }
        Set<String> next = new LinkedHashSet<>();
        findings.stream().limit(3).forEach(f -> next.add(f.confirmWith()));
        if (!next.isEmpty()) {
            out.line("To confirm or get detail: " + String.join("; ", next) + ".");
        }
        references.forEach(out::reference);
        return out;
    }

    private static void health(ToolResult r, List<Finding> findings, List<String> normal) {
        if (r.verdict().startsWith("Status UP")) {
            normal.add("health " + r.verdict().replace("Status UP: ", "UP, ").replace(".", ""));
            return;
        }
        StringBuilder text = new StringBuilder(r.verdict());
        r.lines().stream().limit(3).forEach(l -> text.append(" | ").append(l.trim()));
        findings.add(new Finding(90, "health", text.toString(), "health (component details)"));
    }

    private static void metrics(ToolResult r, List<Finding> findings, List<String> normal) {
        List<String> ok = new ArrayList<>();
        for (String line : r.lines()) {
            int colon = line.indexOf(':');
            String label = colon > 0 ? line.substring(0, colon) : line;
            if (line.contains("SUSPICIOUS")) {
                findings.add(new Finding(metricSeverity(label), "metrics", line, "metric <name> (one metric with tags)"));
            } else if (line.endsWith("-> ok")) {
                ok.add(label.replace("In-flight requests", "in-flight").toLowerCase());
            } else if (line.startsWith("Not exposed")) {
                normal.add("(metrics " + line.toLowerCase() + ")");
            }
        }
        if (!ok.isEmpty()) {
            normal.add(String.join(", ", ok));
        }
    }

    /** Causes above symptoms. HTTP errors and latency are what the user already reports. */
    static int metricSeverity(String label) {
        String l = label.toLowerCase();
        if (l.startsWith("live data")) {
            return 78;
        }
        if (l.startsWith("db pool")) {
            return 76;
        }
        if (l.startsWith("kafka")) {
            return 74;
        }
        if (l.startsWith("executor")) {
            return 72;
        }
        if (l.startsWith("gc")) {
            return 68;
        }
        if (l.startsWith("heap")) {
            return 62;
        }
        if (l.startsWith("threads") || l.startsWith("process cpu")) {
            return 55;
        }
        return 40;
    }

    private static void threads(ToolResult r, List<Finding> findings, List<String> normal) {
        String v = r.verdict();
        if (v.startsWith("DEADLOCK")) {
            // The cycle names the locks and the code lines. With it, most agents need no thread_dump_summary call.
            List<String> cycle = r.lines().stream()
                    .filter(l -> l.startsWith("Deadlock ") || l.startsWith("  \"") || l.startsWith("Contention:"))
                    .limit(7).map(l -> shortClassNames(l.trim())).toList();
            findings.add(new Finding(100, "threads", v, "thread_dump_summary (full stacks only, the cycle is above)", cycle));
        } else if (v.startsWith("POOL SATURATED")) {
            StringBuilder text = new StringBuilder(v);
            r.lines().stream().filter(l -> l.contains("likely a symptom")).limit(1)
                    .forEach(l -> text.append(" | ").append(l.trim()));
            findings.add(new Finding(80, "threads", text.toString(), "thread_dump_summary (pools and stacks)"));
        } else {
            normal.add("threads: no deadlock, no saturated pool");
        }
    }

    private static void errors(ToolResult r, List<Finding> findings, List<String> normal) {
        String v = r.verdict();
        if (v.startsWith("No ERROR or WARN") || v.startsWith("No log events")) {
            normal.add("log: " + v.replace(".", "").toLowerCase());
            return;
        }
        StringBuilder text = new StringBuilder(v);
        r.lines().stream().filter(l -> l.trim().startsWith("sample:")).limit(1)
                .forEach(l -> text.append(" | ").append(l.trim()));
        // A flood of events is a lead of its own. A few events are usually a symptom of something else.
        int severity = eventCount(v) >= ERROR_FLOOD ? 70 : 50;
        findings.add(new Finding(severity, "errors", text.toString(), "recent_errors (all groups, longer window)"));
    }

    private static void migrations(ToolResult r, List<Finding> findings, List<String> normal) {
        String v = r.verdict();
        if (v.contains("not applied")) {
            StringBuilder text = new StringBuilder(v);
            r.lines().stream().limit(2).forEach(l -> text.append(" | ").append(l.trim()));
            findings.add(new Finding(85, "migrations", text.toString(), "migrations (full list)"));
        } else {
            normal.add("migrations: " + v.replace(".", "").toLowerCase());
        }
    }

    private static void config(ToolResult r, List<Finding> findings, List<String> normal, List<String> context) {
        for (String line : r.lines()) {
            if (line.startsWith("OVERRIDE ")) {
                String text = line.substring("OVERRIDE ".length());
                String key = text.contains(" = ") ? text.substring(0, text.indexOf(" = ")) : "<name>";
                findings.add(new Finding(45, "config", "Runtime override: " + text, "config_property " + key));
            } else if (line.startsWith("Active profiles") || line.startsWith("Source outside")) {
                context.add("Config: " + line);
            }
        }
        if (r.verdict().startsWith("No packaged")) {
            normal.add("config: no packaged value overridden");
        }
    }
}
