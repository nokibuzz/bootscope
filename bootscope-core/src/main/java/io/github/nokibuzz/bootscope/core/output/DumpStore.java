package io.github.nokibuzz.bootscope.core.output;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Saves full raw data (for example a whole thread dump) to disk so a tool can return a short summary
 * plus a path. Files are readable by the owner only.
 */
public final class DumpStore {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final Path dir;
    private final Clock clock;

    public DumpStore(Path dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
    }

    public DumpStore(Path dir) {
        this(dir, Clock.systemUTC());
    }

    public Path save(String target, String kind, String extension, String content) {
        try {
            Files.createDirectories(dir);
            String safeTarget = target.replaceAll("[^A-Za-z0-9._-]", "_");
            Path file = dir.resolve(safeTarget + "-" + kind + "-" + STAMP.format(clock.instant()) + "." + extension);
            Files.writeString(file, content);
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Non-POSIX file system (Windows): keep default permissions.
            }
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot save " + kind + " to " + dir, e);
        }
    }
}
