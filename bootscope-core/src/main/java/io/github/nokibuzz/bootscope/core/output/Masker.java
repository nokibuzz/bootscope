package io.github.nokibuzz.bootscope.core.output;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes secrets before anything reaches the model. Three layers:
 * <ol>
 *   <li>Key names: a value whose key matches a pattern (for example {@code .*password.*}) is masked.</li>
 *   <li>Known formats in free text: {@code key=value} pairs with secret-looking keys, URL credentials,
 *       bearer tokens, JWTs, private-key blocks and common token prefixes.</li>
 *   <li>Entropy: long mixed-case alphanumeric strings that look like generated keys.</li>
 * </ol>
 * Masking is deliberately aggressive. A masked harmless value costs little. A leaked key costs a lot.
 */
public final class Masker {

    public static final String MASK = "******";

    public static final List<String> DEFAULT_PATTERNS = List.of(
            ".*password.*", ".*passwd.*", ".*pwd.*", ".*secret.*", ".*token.*", ".*key.*", ".*credential.*",
            ".*auth.*", ".*cookie.*", ".*session.*", ".*signature.*", ".*private.*", ".*sas.*",
            ".*vcap_services.*");

    private static final List<Pattern> TEXT_RULES = List.of(
            // -----BEGIN RSA PRIVATE KEY----- ... -----END RSA PRIVATE KEY-----
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)"),
            // eyJhbGciOi... three base64url parts
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"),
            // Provider prefixes: GitHub, Stripe-style, Slack, AWS access key id, Google API key
            Pattern.compile("\\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|[sr]k_(?:live|test)_[A-Za-z0-9]{10,}"
                    + "|xox[abprs]-[A-Za-z0-9-]{10,}|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{35})\\b"));

    /** scheme://user:password@host — keep the user, mask the password. */
    private static final Pattern URL_CREDENTIALS = Pattern.compile("(\\b[a-zA-Z][a-zA-Z0-9+.-]*://[^/\\s:@]+):([^@\\s/]+)@");
    /** Authorization: Bearer xyz / Basic xyz. */
    private static final Pattern AUTH_SCHEME = Pattern.compile("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}");
    /** password=xyz, "apiKey": "xyz", token: xyz. */
    private static final Pattern SECRET_PAIR = Pattern.compile(
            "(?i)([\"']?[\\w.-]*(?:password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|credential|client[_-]?secret)[\\w.-]*[\"']?\\s*[=:]\\s*)"
                    + "(\"[^\"]*\"|'[^']*'|[^\\s,;&\"'}\\]]+)");
    /** Candidate for the entropy check: 24+ characters from a key alphabet. */
    private static final Pattern TOKEN_CANDIDATE = Pattern.compile("[A-Za-z0-9+_=-]{24,}");

    private final List<Pattern> keyPatterns;

    public Masker(List<String> regexes) {
        this.keyPatterns = regexes.stream().map(r -> Pattern.compile(r, Pattern.CASE_INSENSITIVE)).toList();
    }

    public static Masker defaults() {
        return new Masker(DEFAULT_PATTERNS);
    }

    public boolean isSecretKey(String key) {
        return key != null && keyPatterns.stream().anyMatch(p -> p.matcher(key).matches());
    }

    /** Masks the value when the key looks secret, and scrubs the value text in any case. */
    public String mask(String key, String value) {
        if (value == null) {
            return null;
        }
        return isSecretKey(key) ? MASK : scrub(value).text();
    }

    /** Result of scrubbing free text. */
    public record Scrubbed(String text, int masked) {
    }

    /** Masks secrets found inside free text (log lines, exception messages, property values). */
    public Scrubbed scrub(String text) {
        if (text == null || text.isEmpty()) {
            return new Scrubbed(text == null ? "" : text, 0);
        }
        AtomicInteger count = new AtomicInteger();
        String out = text;
        for (Pattern p : TEXT_RULES) {
            out = replace(p, out, m -> MASK, count);
        }
        out = replace(URL_CREDENTIALS, out, m -> m.group(1) + ":" + MASK + "@", count);
        out = replace(AUTH_SCHEME, out, m -> m.group(1) + " " + MASK, count);
        out = replace(SECRET_PAIR, out, m -> m.group(2).equals(MASK) || m.group(2).equals("\"" + MASK + "\"")
                ? m.group() : m.group(1) + MASK, count);
        out = replace(TOKEN_CANDIDATE, out, m -> looksGenerated(m.group()) ? MASK : m.group(), count);
        return new Scrubbed(out, count.get());
    }

    private interface Replacement {
        String apply(Matcher m);
    }

    private static String replace(Pattern p, String text, Replacement r, AtomicInteger count) {
        Matcher m = p.matcher(text);
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        while (m.find()) {
            String replacement = r.apply(m);
            if (!replacement.equals(m.group())) {
                count.incrementAndGet();
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            any = true;
        }
        if (!any) {
            return text;
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * A generated key mixes upper case, lower case and digits and has high Shannon entropy. Hex
     * hashes (git commits, checksums) and UUIDs are single-case, so they are not masked.
     */
    static boolean looksGenerated(String s) {
        boolean upper = false;
        boolean lower = false;
        boolean digit = false;
        for (char c : s.toCharArray()) {
            upper |= Character.isUpperCase(c);
            lower |= Character.isLowerCase(c);
            digit |= Character.isDigit(c);
        }
        return upper && lower && digit && entropy(s) >= 4.0;
    }

    static double entropy(String s) {
        int[] counts = new int[128];
        int n = 0;
        for (char c : s.toCharArray()) {
            if (c < 128) {
                counts[c]++;
                n++;
            }
        }
        double h = 0;
        for (int c : counts) {
            if (c > 0) {
                double p = (double) c / n;
                h -= p * (Math.log(p) / Math.log(2));
            }
        }
        return h;
    }
}
