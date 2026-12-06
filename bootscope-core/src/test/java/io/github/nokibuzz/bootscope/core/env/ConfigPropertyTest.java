package io.github.nokibuzz.bootscope.core.env;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import org.junit.jupiter.api.Test;

class ConfigPropertyTest {

    private final ConfigProperty tool = new ConfigProperty(Masker.defaults());

    @Test
    void showsTheWinningSourceAndWhatItShadows() {
        ToolResult r = tool.summarize("shop", "shop.checkout.timeout-ms",
                Fixtures.json("wrong-property", "env_shop.checkout.timeout-ms.json"), 0);

        assertThat(r.verdict()).isEqualTo(
                "shop.checkout.timeout-ms = \"5\" from 'file:/etc/faulty-shop/overrides.properties'. It shadows 1 other source(s).");
        assertThat(r.lines().get(1)).startsWith("shadowed ").contains("application.properties").contains("\"2000\"");
    }

    @Test
    void masksEveryValueOfASecretProperty() {
        ToolResult r = tool.summarize("shop", "spring.datasource.password",
                Fixtures.json("healthy", "env_spring.datasource.password.json"), 0);
        String text = r.render(800);

        assertThat(text).doesNotContain("shop-demo-password").contains("\"******\"");
        assertThat(text).contains("The name looks secret");
    }
}
