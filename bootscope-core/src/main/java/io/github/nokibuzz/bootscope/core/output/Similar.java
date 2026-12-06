package io.github.nokibuzz.bootscope.core.output;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Ranks names by similarity to a name the agent asked for and did not find. An agent cannot use a
 * tool if it cannot name the input, so every "not found" answer offers the closest names.
 */
public final class Similar {

    private Similar() {
    }

    public static List<String> rank(Collection<String> names, String wanted, int limit) {
        String w = wanted.toLowerCase(Locale.ROOT);
        List<String> words = List.of(w.split("[._\\-\\[\\]]+"));
        record Scored(String name, int shared, int distance) {
        }
        List<Scored> scored = new ArrayList<>();
        for (String candidate : names) {
            String lower = candidate.toLowerCase(Locale.ROOT);
            List<String> parts = List.of(lower.split("[._\\-\\[\\]]+"));
            int shared = (int) words.stream()
                    .filter(x -> x.length() >= 3 && parts.stream().anyMatch(p -> p.contains(x) || x.contains(p) && p.length() >= 4))
                    .count();
            int distance = distance(w, lower);
            if (shared > 0 || distance <= 3) {
                scored.add(new Scored(candidate, shared, distance));
            }
        }
        return scored.stream()
                .sorted(Comparator.comparingInt(Scored::shared).reversed()
                        .thenComparingInt(Scored::distance)
                        .thenComparing(Scored::name))
                .map(Scored::name)
                .distinct()
                .limit(limit)
                .toList();
    }

    /** Levenshtein distance. */
    public static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
