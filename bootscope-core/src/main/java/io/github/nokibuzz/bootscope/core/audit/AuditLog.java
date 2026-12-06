package io.github.nokibuzz.bootscope.core.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends one JSON line per tool call: time, target, tool, arguments, outcome, response size and
 * duration. It never records response content. A failure to write the audit log never fails the
 * tool call, but it is reported once in the application log file.
 */
public class AuditLog {

    private final Path file;
    private final Clock clock;
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private boolean warned;

    public AuditLog(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
    }

    public static AuditLog disabled() {
        return new AuditLog(null, Clock.systemUTC());
    }

    public boolean enabled() {
        return file != null;
    }

    public Path file() {
        return file;
    }

    public synchronized void record(String target, String tool, Map<String, ?> args, String outcome,
                                    int responseChars, long durationMillis) {
        if (file == null) {
            return;
        }
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("ts", clock.instant().toString());
        line.put("target", target);
        line.put("tool", tool);
        line.put("args", args);
        line.put("outcome", outcome);
        line.put("responseChars", responseChars);
        line.put("durationMs", durationMillis);
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            boolean created = Files.notExists(file);
            Files.writeString(file, mapper.writeValueAsString(line) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (created) {
                try {
                    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
                } catch (UnsupportedOperationException ignored) {
                    // Non-POSIX file system.
                }
            }
        } catch (IOException e) {
            if (!warned) {
                warned = true;
                System.getLogger(AuditLog.class.getName())
                        .log(System.Logger.Level.WARNING, "Cannot write audit log " + file + ": " + e.getMessage());
            }
        }
    }
}
