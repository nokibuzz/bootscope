package io.github.nokibuzz.bootscope.core.inspect;

import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Version, build, git commit, runtime and key dependency versions from /info and /sbom. */
public final class AppInfo {

    static final Set<String> KEY_DEPENDENCIES = Set.of("spring-boot", "spring-core", "spring-kafka",
            "spring-data-jpa", "spring-security-core", "jackson-databind", "hibernate-core", "postgresql",
            "flyway-core", "liquibase-core", "kafka-clients", "HikariCP", "micrometer-core", "tomcat-embed-core",
            "logback-classic", "netty-codec-http");

    private AppInfo() {
    }

    public static ToolResult summarize(String target, JsonNode info, JsonNode sbom, Masker masker, int bytes) {
        JsonNode build = info.path("build");
        JsonNode git = info.path("git");
        String name = build.path("name").asString(build.path("artifact").asString(""));
        String version = build.path("version").asString("");
        String commit = git.path("commit").path("id").isObject()
                ? git.path("commit").path("id").path("abbrev").asString("")
                : git.path("commit").path("id").asString("");
        String verdict = (name.isEmpty() ? "Unnamed app" : Text.inline(name, 60))
                + (version.isEmpty() ? " (no build info: add the build-info goal of spring-boot-maven-plugin)" : " " + Text.inline(version, 40))
                + (commit.isEmpty() ? "" : ", commit " + Text.inline(commit, 12)) + ".";
        ToolResult r = ToolResult.of("app_info", target, verdict).sourceBytes(bytes);
        if (!build.path("time").isMissingNode()) {
            r.line("Built: " + build.path("time").asString());
        }
        if (!git.isMissingNode()) {
            String branch = git.path("branch").asString("");
            String time = git.path("commit").path("time").asString("");
            if (!branch.isEmpty() || !time.isEmpty()) {
                r.line("Git: branch " + Text.inline(branch, 60) + (time.isEmpty() ? "" : ", committed " + time));
            }
        }
        JsonNode java = info.path("java");
        if (!java.isMissingNode()) {
            r.line("Java: " + java.path("version").asString("?") + " (" + Text.inline(java.path("vendor").path("name").asString(""), 40)
                    + ", " + Text.inline(java.path("jvm").path("name").asString(""), 40) + ")");
        }
        JsonNode os = info.path("os");
        if (!os.isMissingNode()) {
            r.line("OS: " + Text.inline(os.path("name").asString("?") + " " + os.path("version").asString("") + " " + os.path("arch").asString(""), 80));
        }
        for (Map.Entry<String, JsonNode> e : info.properties()) {
            if (Set.of("build", "git", "java", "os", "process", "ssl").contains(e.getKey())) {
                continue;
            }
            String value = e.getValue().isValueNode() ? e.getValue().asString() : e.getValue().toString();
            r.line("info." + Text.inline(e.getKey(), 40) + ": " + Text.inline(masker.mask(e.getKey(), value), 160));
        }
        if (sbom != null) {
            List<String> deps = new ArrayList<>();
            for (JsonNode c : sbom.path("components")) {
                String n = c.path("name").asString("");
                if (KEY_DEPENDENCIES.contains(n)) {
                    deps.add(n + " " + c.path("version").asString("?"));
                }
            }
            deps.sort(String::compareTo);
            r.line(deps.isEmpty() ? "SBOM: no key dependencies recognized." : "Key dependencies (SBOM): " + String.join(", ", deps));
        } else {
            r.line("No SBOM exposed (/actuator/sbom). Dependency versions are unknown.");
        }
        return r;
    }
}
