package com.studentonboarding.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        EmbeddedDb embeddedDb,
        Demo demo,
        Worker worker,
        String publicBaseUrl,
        String webhookSecret,
        String tokenKeyBase64,
        Admin admin) {

    public record EmbeddedDb(boolean enabled, String dataDir, int port, boolean clean) {}
    public record Demo(boolean enabled) {}
    public record Worker(boolean enabled, long pollMs, int batchSize, int leaseSeconds) {}
    public record Admin(String username, String password) {}
}
