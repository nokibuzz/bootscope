package io.github.nokibuzz.bootscope.cli;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BootscopeCliApplicationTest {

    @Test
    void translatesFriendlyTargetArguments() {
        String[] out = BootscopeCliApplication.translateArgs(new String[] {
                "--target", "http://localhost:8080/actuator", "--target=pay=http://localhost:8082/actuator",
                "--bootscope.max-response-tokens=500"});

        assertThat(out).containsExactly(
                "--bootscope.targets[0]=http://localhost:8080/actuator",
                "--bootscope.targets[1]=pay=http://localhost:8082/actuator",
                "--bootscope.max-response-tokens=500");
    }

    @Test
    void translatesConfigArgument() {
        assertThat(BootscopeCliApplication.translateArgs(new String[] {"--config", "ops.yml", "--target=http://x/actuator"}))
                .containsExactly("--bootscope.config=ops.yml", "--bootscope.targets[0]=http://x/actuator");
    }
}
