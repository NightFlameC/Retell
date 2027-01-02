package com.retell.auth;

import java.time.Instant;
import java.util.UUID;

public record UserView(UUID id, String email, String displayName, Instant createdAt) {
    public static UserView from(User user) {
        return new UserView(user.id, user.email, user.displayName, user.createdAt);
    }
}
