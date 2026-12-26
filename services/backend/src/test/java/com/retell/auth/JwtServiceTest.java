package com.retell.auth;

import com.retell.common.ApiException;
import com.retell.config.RetellProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtServiceTest {
    private final RetellProperties properties = new RetellProperties(
            new RetellProperties.Jwt("unit-test-secret-that-is-long-enough-for-hmac", 24),
            new RetellProperties.Worker("worker-token"), new RetellProperties.Storage("http://a", "http://b",
            "key", "secret", "bucket", "us-east-1", 10, 100),
            new RetellProperties.Cors(List.of("http://localhost")),
            new RetellProperties.Jobs(60, 3, 30000));

    @Test
    void issuedTokenVerifiesAndKeepsIdentity() {
        User user = new User();
        user.id = UUID.randomUUID();
        user.email = "student@example.com";
        JwtService service = new JwtService(properties);
        UserPrincipal principal = service.verify(service.issue(user));
        assertEquals(user.id, principal.id());
        assertEquals(user.email, principal.email());
    }

    @Test
    void tamperedTokenIsRejected() {
        User user = new User();
        user.id = UUID.randomUUID();
        user.email = "student@example.com";
        JwtService service = new JwtService(properties);
        String token = service.issue(user);
        String tampered = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
        assertThrows(ApiException.class, () -> service.verify(tampered));
    }

    @Test
    void shortSecretIsRefusedAtStartup() {
        RetellProperties weak = new RetellProperties(
                new RetellProperties.Jwt("too-short", 24), null, null, null, null);
        assertThrows(IllegalStateException.class, () -> new JwtService(weak));
    }
}
