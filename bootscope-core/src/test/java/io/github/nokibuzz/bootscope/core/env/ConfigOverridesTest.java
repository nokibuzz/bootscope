package io.github.nokibuzz.bootscope.core.env;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import org.junit.jupiter.api.Test;

class ConfigOverridesTest {

    private static final String PACKAGED = "Config resource 'class path resource [application.properties]' via location 'optional:classpath:/'";

    private static String env(String sources) {
        return "{\"activeProfiles\":[\"prod\"],\"propertySources\":[" + sources + "]}";
    }

    private static String source(String name, String... kv) {
        StringBuilder sb = new StringBuilder("{\"name\":\"" + name.replace("'", "'") + "\",\"properties\":{");
        for (int i = 0; i < kv.length; i += 2) {
            sb.append(i == 0 ? "" : ",").append('"').append(kv[i]).append("\":{\"value\":\"").append(kv[i + 1]).append("\"}");
        }
        return sb.append("}}").toString();
    }

    @Test
    void anExternalFileThatShadowsAPackagedValueIsAnOverride() {
        ToolResult r = ConfigOverrides.summarize("shop", Fixtures.json(env(String.join(",",
                source("file:/etc/shop/overrides.properties", "shop.checkout.timeout-ms", "5", "shop.region", "eu"),
                source("systemProperties", "java.version", "21"),
                source(PACKAGED, "shop.checkout.timeout-ms", "2000", "server.port", "8080")))), Masker.defaults(), 100);

        assertThat(r.verdict()).isEqualTo("1 packaged config value(s) are overridden at runtime.");
        assertThat(r.lines()).contains("OVERRIDE shop.checkout.timeout-ms = \"5\" from 'file:/etc/shop/overrides.properties', "
                + "packaged value \"2000\" in application.properties");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Source outside the app jar: 'file:/etc/shop/overrides.properties' sets 2 properties"));
        assertThat(r.lines()).contains("Active profiles: prod");
    }

    @Test
    void anEnvironmentVariableMatchesThroughRelaxedBinding() {
        ToolResult r = ConfigOverrides.summarize("shop", Fixtures.json(env(String.join(",",
                source("systemEnvironment", "SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE", "2", "HOME", "/home/app"),
                source(PACKAGED, "spring.datasource.hikari.maximum-pool-size", "10")))), Masker.defaults(), 100);

        assertThat(r.lines()).anySatisfy(l -> assertThat(l)
                .startsWith("OVERRIDE spring.datasource.hikari.maximum-pool-size = \"2\" from 'systemEnvironment' "
                        + "(as SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE)"));
    }

    @Test
    void sameValueInTwoSourcesIsNotAnOverrideAndSecretsStayMasked() {
        ToolResult r = ConfigOverrides.summarize("shop", Fixtures.json(env(String.join(",",
                source("commandLineArgs", "server.port", "8080", "spring.datasource.password", "Hunter2-very-secret"),
                source(PACKAGED, "server.port", "8080", "spring.datasource.password", "dev")))), Masker.defaults(), 100);

        assertThat(r.lines()).noneSatisfy(l -> assertThat(l).contains("server.port ="));
        assertThat(String.join("\n", r.lines())).doesNotContain("Hunter2").doesNotContain("\"dev\"");
    }

    @Test
    void relaxedKeysIgnoreCaseDashesAndUnderscores() {
        assertThat(ConfigOverrides.relaxed("SHOP_CHECKOUT_TIMEOUTMS")).isEqualTo(ConfigOverrides.relaxed("shop.checkout.timeout-ms"));
    }
}
