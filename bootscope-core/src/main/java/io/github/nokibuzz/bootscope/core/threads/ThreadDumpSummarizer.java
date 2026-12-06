package io.github.nokibuzz.bootscope.core.threads;

import io.github.nokibuzz.bootscope.core.output.ToolResult;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Contention;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Deadlock;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Edge;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Pool;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Signature;
import java.util.List;
import java.util.stream.Collectors;

/** Renders a {@link ThreadDumpAnalysis} as a verdict plus evidence lines. */
public final class ThreadDumpSummarizer {

    private ThreadDumpSummarizer() {
    }

    public static ToolResult summarize(String target, ThreadDumpAnalysis a, int sourceBytes) {
        ToolResult r = ToolResult.of("thread_dump_summary", target, verdict(a)).sourceBytes(sourceBytes);
        r.line("States (" + a.total() + " threads): " + a.byState().entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", ")));

        for (int i = 0; i < a.deadlocks().size(); i++) {
            r.line("Deadlock " + (i + 1) + ":");
            for (Edge e : a.deadlocks().get(i).edges()) {
                r.line("  \"" + e.thread() + "\" " + e.state() + " waiting for " + e.lock()
                        + " held by \"" + e.heldBy() + "\" at " + e.at());
            }
        }
        for (Pool p : a.saturatedPools()) {
            {
                r.line("Pool \"" + p.prefix() + "\": " + p.busy() + " of " + p.size() + " existing threads busy (SATURATED)"
                        + (p.dominantCount() > 0 ? ", " + p.dominantCount() + " in " + p.dominantSignature() : "")
                        + (p.mostlyWaitingOnOthers() ? " [waiting on other threads' results: likely a symptom]" : ""));
            }
        }
        for (Contention c : a.contention()) {
            r.line("Contention: " + c.waiters() + " threads waiting for " + c.lock() + " held by \"" + c.owner() + "\""
                    + (c.ownerAt().isEmpty() ? "" : " at " + c.ownerAt()));
        }
        List<Signature> sigs = a.busySignatures();
        if (!sigs.isEmpty()) {
            r.line("Repeated stacks of busy threads:");
            sigs.forEach(s -> r.line("  " + s.count() + "x " + s.state() + " " + s.signature()));
        }
        String others = a.pools().stream().filter(p -> !p.saturated())
                .map(p -> p.prefix() + " " + p.busy() + "/" + p.size())
                .collect(Collectors.joining(", "));
        if (!others.isEmpty()) {
            r.line("Other pools (busy/existing threads, at the moment of the dump): " + others);
        }
        return r;
    }

    static String verdict(ThreadDumpAnalysis a) {
        if (a.hasDeadlock()) {
            int threads = a.deadlocks().stream().mapToInt(d -> d.edges().size()).sum();
            Deadlock d = a.deadlocks().get(0);
            return "DEADLOCK: " + threads + " threads in " + a.deadlocks().size() + " cycle(s), e.g. "
                    + d.edges().stream().map(e -> "\"" + e.thread() + "\"").collect(Collectors.joining(" <-> ")) + ".";
        }
        List<Pool> saturated = a.saturatedPools();
        if (!saturated.isEmpty()) {
            Pool p = saturated.get(0);
            return "POOL SATURATED: \"" + p.prefix() + "\" has all " + p.size() + " threads busy"
                    + (p.dominantCount() > 0 ? ", " + p.dominantCount() + " of them in " + p.dominantSignature() : "")
                    + (saturated.size() > 1 ? " (+" + (saturated.size() - 1) + " more saturated pool(s))" : "") + ".";
        }
        if (!a.contention().isEmpty()) {
            Contention c = a.contention().get(0);
            return "LOCK CONTENTION: " + c.waiters() + " threads waiting for " + c.lock() + " held by \"" + c.owner() + "\".";
        }
        return "No deadlock, saturated pool or lock contention found.";
    }
}
