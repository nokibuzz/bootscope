package io.github.nokibuzz.bootscope.core;

import io.github.nokibuzz.bootscope.core.metrics.MetricValues;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Loads Actuator responses recorded from faulty-shop by {@code scripts/record-fixtures.sh}. */
public final class Fixtures {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private Fixtures() {
    }

    public static Path dir(String scenario) {
        try {
            return Path.of(Fixtures.class.getResource("/fixtures/" + scenario).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String raw(String scenario, String file) {
        try {
            return Files.readString(dir(scenario).resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode json(String scenario, String file) {
        return MAPPER.readTree(raw(scenario, file));
    }

    public static JsonNode json(String inline) {
        return MAPPER.readTree(inline);
    }

    /** All recorded metrics of a scenario, keyed like {@code MetricQuery.key()}. */
    public static MetricValues metrics(String scenario) {
        Map<String, JsonNode> map = new HashMap<>();
        try (Stream<Path> files = Files.list(dir(scenario).resolve("metrics"))) {
            files.forEach(f -> {
                String name = f.getFileName().toString().replaceFirst("\\.json$", "");
                String key = name.replace("__", "?").replace('=', ':');
                try {
                    map.put(key, MAPPER.readTree(Files.readString(f)));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new MetricValues(map);
    }
}
