package com.retell.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "retell")
public record RetellProperties(Jwt jwt, Worker worker, Storage storage, Cors cors, Jobs jobs) {
    public record Jwt(String secret, int ttlHours) {}
    public record Worker(String token) {}
    public record Storage(String endpoint, String publicEndpoint, String accessKey, String secretKey,
                          String bucket, String region, int urlTtlMinutes, long maxUploadBytes) {}
    public record Cors(List<String> allowedOrigins) {}
    public record Jobs(int leaseSeconds, int maxAttempts, long sweepDelayMs) {}
}
