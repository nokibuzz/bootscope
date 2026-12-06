package io.github.nokibuzz.bootscope.core.output;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskerTest {

    private final Masker masker = Masker.defaults();

    private String scrub(String s) {
        return masker.scrub(s).text();
    }

    @Test
    void masksCredentialsInUrls() {
        assertThat(scrub("endpoint=https://shop-svc:Demo-Pa55word-123@payments.internal:8443/v2"))
                .isEqualTo("endpoint=https://shop-svc:******@payments.internal:8443/v2");
        assertThat(scrub("jdbc:postgresql://shop:hunter2@db:5432/shop")).contains("shop:******@db");
    }

    @Test
    void masksSecretPairsAuthHeadersAndKnownTokenFormats() {
        assertThat(scrub("login failed password=hunter2 user=bob")).isEqualTo("login failed password=****** user=bob");
        assertThat(scrub("{\"apiKey\": \"abc123\"}")).doesNotContain("abc123");
        assertThat(scrub("Authorization: Bearer abcdefghijklmnop.qrs")).isEqualTo("Authorization: Bearer ******");
        assertThat(scrub("token eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U"))
                .doesNotContain("eyJ");
        assertThat(scrub("key AKIAIOSFODNN7EXAMPLE used")).isEqualTo("key ****** used");
        assertThat(scrub("ghp_aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789")).isEqualTo(Masker.MASK);
        assertThat(scrub("-----BEGIN RSA PRIVATE KEY-----\nMIIEow\n-----END RSA PRIVATE KEY-----")).isEqualTo(Masker.MASK);
    }

    @Test
    void masksHighEntropyKeysButNotHashesUuidsOrCode() {
        assertThat(scrub("value Zx9Qm2Lr7Vt4Kp8Wn3Hs6Yd1Bf5Gc0Ja")).isEqualTo("value " + Masker.MASK);
        String harmless = "commit 3f2a9c1e8b7d6f5a4c3b2a1908f7e6d5c4b3a291, id 2d3f4c1a-9b8e-4f7a-8c6d-5e4f3a2b1c0d, "
                + "at io.github.nokibuzz.faultyshop.shop.InventoryService.reserve(InventoryService.java:31), "
                + "Pool \"http-nio-8080-exec\", PaymentGatewayClient, file default-threaddump-20261206T004401";
        assertThat(scrub(harmless)).isEqualTo(harmless);
    }

    @Test
    void countsWhatItMasks() {
        assertThat(masker.scrub("password=a secret=b plain=c").masked()).isEqualTo(2);
        assertThat(masker.scrub("nothing to see").masked()).isZero();
    }

    @Test
    void keyBasedMaskingUsesUserPatterns() {
        Masker custom = new Masker(java.util.List.of(".*iban.*"));
        assertThat(custom.mask("customer.iban", "RS35260005601001611379")).isEqualTo(Masker.MASK);
        assertThat(custom.mask("customer.name", "Demo")).isEqualTo("Demo");
    }
}
