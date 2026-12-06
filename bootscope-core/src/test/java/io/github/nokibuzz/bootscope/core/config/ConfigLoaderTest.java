package io.github.nokibuzz.bootscope.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nokibuzz.bootscope.core.target.Auth;
import io.github.nokibuzz.bootscope.core.target.Target;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigLoaderTest {

    @TempDir
    Path dir;

    private final ConfigLoader loader = new ConfigLoader();

    private Path write(String yaml) throws Exception {
        Path f = dir.resolve("bootscope.yml");
        Files.writeString(f, yaml);
        return f;
    }

    @Test
    void readsTargetsAuthPolicyToolsAndAudit() throws Exception {
        Settings s = loader.load(write("""
                targets:
                  orders:
                    actuator: http://localhost:8081/actuator
                    auth: { type: bearer, token-env: ORDERS_ACTUATOR_TOKEN }
                  payments:
                    actuator: https://payments.internal/actuator
                    environment: prod
                    auth: { type: basic, username-env: PAY_USER, password-env: PAY_PASS }
                policy:
                  actions: disabled
                  mask: [".*iban.*"]
                  max-response-tokens: 600
                  rate-limit-per-minute: 10
                tools:
                  disabled: [config_property]
                audit:
                  file: ~/logs/bootscope-audit.jsonl
                """), List.of(), dir);

        assertThat(s.targets()).extracting(Target::name).containsExactly("orders", "payments");
        assertThat(s.targets().get(0).auth()).isEqualTo(new Auth.Bearer("ORDERS_ACTUATOR_TOKEN"));
        assertThat(s.targets().get(1).isProduction()).isTrue();
        assertThat(s.maskPatterns()).contains(".*password.*", ".*iban.*");
        assertThat(s.maxResponseTokens()).isEqualTo(600);
        assertThat(s.rateLimitPerMinute()).isEqualTo(10);
        assertThat(s.disabledTools()).containsExactly("config_property");
        assertThat(s.auditFile()).isEqualTo(dir.resolve("logs/bootscope-audit.jsonl"));
    }

    @Test
    void rejectsALiteralSecretInTheConfigFile() throws Exception {
        Path f = write("""
                targets:
                  orders:
                    actuator: http://localhost:8081/actuator
                    auth: { type: bearer, token: eyJhbGciOiJIUzI1NiJ9.secret }
                """);

        assertThatThrownBy(() -> loader.load(f, List.of(), dir))
                .isInstanceOf(ConfigLoader.ConfigException.class)
                .hasMessageContaining("targets.orders.auth.token is not allowed")
                .hasMessageContaining("environment variable")
                .hasMessageNotContaining("eyJhbGci");
    }

    @Test
    void rejectsAValueWhereAVariableNameBelongs() throws Exception {
        Path f = write("""
                targets:
                  orders:
                    actuator: http://localhost:8081/actuator
                    auth: { type: bearer, token-env: "s3cr3t-value!" }
                """);

        assertThatThrownBy(() -> loader.load(f, List.of(), dir))
                .hasMessageContaining("must be an environment variable name");
    }

    @Test
    void rejectsUnknownToolsAndUnknownKeys() throws Exception {
        assertThatThrownBy(() -> loader.load(write("tools:\n  disabled: [heap_dump]\n"), List.of(), dir))
                .hasMessageContaining("unknown tool 'heap_dump'");
        assertThatThrownBy(() -> loader.load(write("policy:\n  max-tokens: 5\n"), List.of(), dir))
                .isInstanceOf(ConfigLoader.ConfigException.class);
    }

    @Test
    void mergesCommandLineTargetsAndAppliesDefaults() throws Exception {
        Settings s = loader.load(write("""
                targets:
                  default:
                    actuator: http://localhost:8081/actuator
                """), List.of("http://localhost:8082/actuator"), dir);

        assertThat(s.targets()).extracting(Target::name).containsExactly("default", "default2");
        assertThat(s.maxResponseTokens()).isEqualTo(Settings.DEFAULT_MAX_RESPONSE_TOKENS);
        assertThat(s.auditFile()).isEqualTo(dir.resolve(".bootscope/audit.jsonl"));
        assertThat(s.actions()).isEqualTo("disabled");
    }

    @Test
    void worksWithoutAConfigFile() {
        Settings s = loader.load(null, List.of("http://localhost:8080/actuator"), dir);

        assertThat(s.targets()).hasSize(1);
        assertThat(s.targets().get(0).auth()).isInstanceOf(Auth.None.class);
    }
}
