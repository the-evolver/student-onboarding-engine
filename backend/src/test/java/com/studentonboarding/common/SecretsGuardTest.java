package com.studentonboarding.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretsGuardTest {
    private static AppProperties props(boolean demo, String webhook, String key, String adminPw) {
        return new AppProperties(null, new AppProperties.Demo(demo), null, "http://x", webhook, key, new AppProperties.Admin("admin", adminPw));
    }

    @Test
    void demoDefaultsAreRejectedOutsideDemoMode() {
        var p = props(false, SecretsGuard.DEMO_WEBHOOK_SECRET, SecretsGuard.DEMO_TOKEN_KEY, SecretsGuard.DEMO_ADMIN_PASSWORD);
        assertThat(SecretsGuard.problems(p)).hasSize(3);
        assertThatThrownBy(() -> new SecretsGuard(p).check()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_WEBHOOK_SECRET").hasMessageContaining("APP_TOKEN_KEY").hasMessageContaining("APP_ADMIN_PASSWORD");
    }

    @Test
    void demoModeOnlyWarns() {
        new SecretsGuard(props(true, SecretsGuard.DEMO_WEBHOOK_SECRET, SecretsGuard.DEMO_TOKEN_KEY, SecretsGuard.DEMO_ADMIN_PASSWORD)).check();
    }

    @Test
    void weakOrMalformedValuesAreRejected() {
        assertThat(SecretsGuard.problems(props(false, "short", "bm90LTMyLWJ5dGVz", "abc"))).hasSize(3);
        assertThat(SecretsGuard.problems(props(false, "a-long-enough-webhook-secret", "%%%", "long-enough-pw"))).containsExactly("APP_TOKEN_KEY is not valid base64");
    }

    @Test
    void strongValuesPass() {
        var p = props(false, "a-long-enough-webhook-secret", "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", "long-enough-pw");
        assertThat(SecretsGuard.problems(p)).isEmpty();
        new SecretsGuard(p).check();
    }
}
