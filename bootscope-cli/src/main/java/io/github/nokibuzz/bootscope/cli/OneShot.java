package io.github.nokibuzz.bootscope.cli;

import io.github.nokibuzz.bootscope.core.BootscopeService;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.config.ConfigLoader;
import io.github.nokibuzz.bootscope.core.config.Settings;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs one tool from the terminal and prints the answer, without an agent and without MCP:
 * {@code java -jar bootscope.jar --target URL --call triage}. Useful for a human on call, for scripts,
 * and to see exactly what an agent would see. The same policy, masking, budget and audit apply.
 */
final class OneShot {

    static final String USAGE = """
            Usage: bootscope --target <actuator-url> --call <tool> [argument]
              tools without an argument: triage, list_targets, health, metrics_snapshot, thread_dump_summary,
                                         recent_errors, migrations, scheduled_tasks, app_info, loggers
              tools with an argument:    config_property <name>, metric <name>, http_mappings <filter>
            Without --call, Bootscope runs as an MCP server over stdio.""";

    private OneShot() {
    }

    static boolean requested(String[] args) {
        for (String a : args) {
            if (a.equals("--call") || a.startsWith("--call=")) {
                return true;
            }
        }
        return false;
    }

    /** Returns the process exit code: 0 for an answer, 2 for a usage error. */
    static int run(String[] args) {
        List<String> targets = new ArrayList<>();
        String config = null;
        String tool = null;
        String argument = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--target") && i + 1 < args.length) {
                targets.add(args[++i]);
            } else if (a.startsWith("--target=")) {
                targets.add(a.substring("--target=".length()));
            } else if (a.equals("--config") && i + 1 < args.length) {
                config = args[++i];
            } else if (a.startsWith("--config=")) {
                config = a.substring("--config=".length());
            } else if (a.equals("--call") && i + 1 < args.length) {
                tool = args[++i];
            } else if (a.startsWith("--call=")) {
                tool = a.substring("--call=".length());
            } else if (!a.startsWith("--") && tool != null && argument == null) {
                argument = a;
            }
        }
        if (tool == null) {
            System.err.println(USAGE);
            return 2;
        }
        Settings settings = new ConfigLoader().load(config == null ? null : Path.of(config), targets,
                Path.of(System.getProperty("user.home")));
        BootscopeService service = new BootscopeService(settings, new ActuatorClient(), Clock.systemUTC());
        String out = switch (tool) {
            case "triage" -> service.triage(null);
            case "list_targets" -> service.listTargets();
            case "health" -> service.health(null);
            case "metrics_snapshot" -> service.metricsSnapshot(null);
            case "thread_dump_summary" -> service.threadDumpSummary(null);
            case "recent_errors" -> service.recentErrors(null, null, null);
            case "migrations" -> service.migrations(null);
            case "scheduled_tasks" -> service.scheduledTasks(null);
            case "app_info" -> service.appInfo(null);
            case "loggers" -> service.loggers(null, null);
            case "config_property" -> argument == null ? null : service.configProperty(null, argument);
            case "metric" -> argument == null ? null : service.metric(null, argument, null);
            case "http_mappings" -> service.httpMappings(null, argument);
            default -> null;
        };
        if (out == null) {
            System.err.println("Unknown tool or missing argument: " + tool + "\n" + USAGE);
            return 2;
        }
        System.out.println(forHumans(out));
        return 0;
    }

    /** Drops the data fence and the note to the model. A human reads the answer directly. */
    static String forHumans(String answer) {
        StringBuilder sb = new StringBuilder();
        for (String line : answer.split("\n")) {
            if (line.startsWith("<bootscope-data") || line.startsWith("</bootscope-data>")
                    || line.startsWith("Text inside bootscope-data")) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString().stripTrailing();
    }
}
