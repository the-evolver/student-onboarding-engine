package com.studentonboarding.common;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Fails startup outside demo mode when a secret is missing, too weak, or still the value committed in
 * application.yml. Demo mode only logs, so `./mvnw spring-boot:run` keeps working out of the box.
 */
@Component
public class SecretsGuard {
    static final String DEMO_WEBHOOK_SECRET = "demo-webhook-secret-change-me";
    static final String DEMO_TOKEN_KEY = "Ki0766Ke7cmimK5t9JU7XGa28/BCtcDf3hV1QOFlyFs=";
    static final String DEMO_ADMIN_PASSWORD = "admin123";

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SecretsGuard.class);
    private final AppProperties props;

    public SecretsGuard(AppProperties props) {
        this.props = props;
    }

    @PostConstruct
    void check() {
        List<String> problems = problems(props);
        if (problems.isEmpty()) return;
        if (props.demo().enabled()) {
            log.warn("Demo mode with default or weak settings ({}). Fine for the synthetic demo; never use it for real data.",
                    String.join("; ", problems));
            return;
        }
        throw new IllegalStateException("Refusing to start outside demo mode: " + String.join("; ", problems)
                + ". Set them via environment variables (see .env.example).");
    }

    static List<String> problems(AppProperties p) {
        List<String> out = new ArrayList<>();
        String wh = p.webhookSecret();
        if (wh == null || wh.isBlank() || wh.equals(DEMO_WEBHOOK_SECRET) || wh.length() < 16)
            out.add("APP_WEBHOOK_SECRET must be set to a non-demo value of at least 16 characters");
        String key = p.tokenKeyBase64();
        if (key == null || key.equals(DEMO_TOKEN_KEY)) {
            out.add("APP_TOKEN_KEY must be set to a non-demo key");
        } else {
            try {
                if (Base64.getDecoder().decode(key.trim()).length != 32) out.add("APP_TOKEN_KEY must be 32 random bytes, base64-encoded");
            } catch (IllegalArgumentException e) {
                out.add("APP_TOKEN_KEY is not valid base64");
            }
        }
        String pw = p.admin() == null ? null : p.admin().password();
        if (pw == null || pw.equals(DEMO_ADMIN_PASSWORD) || pw.length() < 10)
            out.add("APP_ADMIN_PASSWORD must be set to a non-demo value of at least 10 characters");
        return out;
    }
}
