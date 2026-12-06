package io.github.nokibuzz.bootscope.core.threads;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** The parts of one Actuator thread-dump entry that the analysis needs. */
record ThreadInfo(long id, String name, String state, String lockName, long lockOwnerId,
                  String lockOwnerName, List<Frame> frames) {

    record Frame(String className, String methodName, String fileName, int lineNumber) {

        String shortName() {
            int dot = className.lastIndexOf('.');
            return (dot >= 0 ? className.substring(dot + 1) : className) + "." + methodName;
        }

        String location() {
            return className + "." + methodName
                    + (fileName == null || fileName.isEmpty() ? "" : "(" + fileName + ":" + lineNumber + ")");
        }
    }

    static ThreadInfo from(JsonNode t) {
        List<Frame> frames = new ArrayList<>();
        for (JsonNode f : t.path("stackTrace")) {
            frames.add(new Frame(f.path("className").asString(""), f.path("methodName").asString(""),
                    f.path("fileName").asString(""), f.path("lineNumber").asInt(-1)));
        }
        String lockName = t.path("lockName").isNull() ? null : t.path("lockName").asString(null);
        String ownerName = t.path("lockOwnerName").isNull() ? null : t.path("lockOwnerName").asString(null);
        return new ThreadInfo(t.path("threadId").asLong(), t.path("threadName").asString(""),
                t.path("threadState").asString("UNKNOWN"), lockName, t.path("lockOwnerId").asLong(-1),
                ownerName, frames);
    }

    boolean waitsOnOwnedLock() {
        return lockOwnerId >= 0 && ("BLOCKED".equals(state) || "WAITING".equals(state) || "TIMED_WAITING".equals(state));
    }
}
