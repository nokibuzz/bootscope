package io.github.nokibuzz.bootscope.core.output;

import java.util.Locale;

/** Small text helpers shared by summarizers. */
public final class Text {

    private Text() {
    }

    /**
     * Makes a value from the target safe to print on one line: removes control characters and
     * line breaks (a common prompt-injection carrier) and caps the length.
     */
    public static String inline(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        String clean = value.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").strip();
        if (clean.length() > maxChars) {
            return clean.substring(0, Math.max(0, maxChars - 1)) + "…";
        }
        return clean;
    }

    public static String inline(String value) {
        return inline(value, 120);
    }

    public static String mib(double bytes) {
        return String.format(Locale.ROOT, "%.0f MiB", bytes / (1024 * 1024));
    }

    public static String pct(double fraction) {
        return String.format(Locale.ROOT, "%.0f%%", fraction * 100);
    }

    public static String num(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    public static String millis(double seconds) {
        return String.format(Locale.ROOT, "%.0f ms", seconds * 1000);
    }
}
