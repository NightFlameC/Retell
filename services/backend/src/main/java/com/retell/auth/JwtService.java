package com.retell.auth;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.retell.common.ApiException;
import com.retell.config.RetellProperties;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Service
public class JwtService {
    private final byte[] secret;
    private final Duration ttl;

    public JwtService(RetellProperties properties) {
        String configured = properties.jwt().secret();
        if (configured == null || configured.length() < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 32 characters");
        }
        this.secret = configured.getBytes(StandardCharsets.UTF_8);
        this.ttl = Duration.ofHours(properties.jwt().ttlHours());
    }

    public String issue(User user) {
        Instant now = Instant.now();
        JsonObject header = new JsonObject();
        header.addProperty("alg", "HS256");
        header.addProperty("typ", "JWT");
        JsonObject payload = new JsonObject();
        payload.addProperty("sub", user.id.toString());
        payload.addProperty("email", user.email);
        payload.addProperty("iat", now.getEpochSecond());
        payload.addProperty("exp", now.plus(ttl).getEpochSecond());
        String content = encode(header.toString()) + "." + encode(payload.toString());
        return content + "." + encode(sign(content));
    }

    public UserPrincipal verify(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) throw new IllegalArgumentException("format");
            String content = parts[0] + "." + parts[1];
            byte[] supplied = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(supplied, sign(content))) throw new IllegalArgumentException("signature");
            JsonObject payload = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(parts[1]),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            if (payload.get("exp").getAsLong() <= Instant.now().getEpochSecond()) {
                throw new IllegalArgumentException("expired");
            }
            return new UserPrincipal(UUID.fromString(payload.get("sub").getAsString()),
                    payload.get("email").getAsString());
        } catch (Exception ex) {
            throw ApiException.unauthorized("INVALID_TOKEN", "登录状态无效或已过期");
        }
    }

    private byte[] sign(String content) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot sign token", ex);
        }
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}
