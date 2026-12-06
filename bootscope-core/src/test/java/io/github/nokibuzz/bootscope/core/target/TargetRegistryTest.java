package io.github.nokibuzz.bootscope.core.target;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class TargetRegistryTest {

    @Test
    void bareUrlBecomesDefaultTarget() {
        TargetRegistry r = TargetRegistry.parse(List.of("http://localhost:8080/actuator/"));

        assertThat(r.resolve(null).name()).isEqualTo("default");
        assertThat(r.resolve("").actuatorUrl()).hasToString("http://localhost:8080/actuator");
        assertThat(r.resolve(null).resolve("")).hasToString("http://localhost:8080/actuator");
        assertThat(r.resolve(null).resolve("/health")).hasToString("http://localhost:8080/actuator/health");
    }

    @Test
    void namedTargetsNeedANameWhenThereAreSeveral() {
        TargetRegistry r = TargetRegistry.parse(List.of("orders=http://localhost:8081/actuator",
                "payments=http://localhost:8082/actuator"));

        assertThat(r.resolve("payments").actuatorUrl().getPort()).isEqualTo(8082);
        assertThatThrownBy(() -> r.resolve(null)).hasMessageContaining("orders, payments");
        assertThatThrownBy(() -> r.resolve("billing")).hasMessageContaining("Unknown target 'billing'");
    }

    @Test
    void rejectsNonHttpUrls() {
        assertThatThrownBy(() -> TargetRegistry.parse(List.of("file:///etc/passwd")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
