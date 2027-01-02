package com.retell.auth;

import com.retell.common.ApiException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final JwtService jwt;

    public AuthService(UserRepository users, PasswordEncoder passwords, JwtService jwt) {
        this.users = users;
        this.passwords = passwords;
        this.jwt = jwt;
    }

    @Transactional
    public AuthResponse register(String email, String password, String displayName) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (users.findByEmailIgnoreCase(normalized).isPresent()) {
            throw ApiException.conflict("EMAIL_TAKEN", "该邮箱已注册");
        }
        Instant now = Instant.now();
        User user = new User();
        user.id = UUID.randomUUID();
        user.email = normalized;
        user.passwordHash = passwords.encode(password);
        user.displayName = displayName.trim();
        user.createdAt = now;
        user.updatedAt = now;
        users.save(user);
        return new AuthResponse(jwt.issue(user), "Bearer", UserView.from(user));
    }

    @Transactional(readOnly = true)
    public AuthResponse login(String email, String password) {
        User user = users.findByEmailIgnoreCase(email.trim())
                .orElseThrow(() -> ApiException.unauthorized("INVALID_CREDENTIALS", "邮箱或密码不正确"));
        if (!passwords.matches(password, user.passwordHash)) {
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "邮箱或密码不正确");
        }
        return new AuthResponse(jwt.issue(user), "Bearer", UserView.from(user));
    }

    @Transactional(readOnly = true)
    public UserView me(UUID userId) {
        return UserView.from(users.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("USER_NOT_FOUND", "用户不存在")));
    }
}
