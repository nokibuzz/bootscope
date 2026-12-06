package io.github.nokibuzz.bootscope.core.metrics;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** One request to {@code /actuator/metrics/{name}}, optionally filtered by tags ({@code key:value}). */
public record MetricQuery(String name, List<String> tags) {

    public static MetricQuery of(String name, String... tags) {
        return new MetricQuery(name, List.of(tags));
    }

    /** Stable key, also used as the fixture file name in tests. */
    public String key() {
        return tags.isEmpty() ? name : name + "?" + String.join("&", tags);
    }

    public String path() {
        StringBuilder sb = new StringBuilder("/metrics/").append(name);
        for (int i = 0; i < tags.size(); i++) {
            sb.append(i == 0 ? '?' : '&').append("tag=")
                    .append(URLEncoder.encode(tags.get(i), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }
}
