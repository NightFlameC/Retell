package com.retell.ai.common;

import com.retell.ai.config.AiProperties;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * 当前登录用户提取接口（严格遵守接口规范 1.2 & 6：user_id 永远来自 JWT 鉴权上下文，不信任请求体中的 user_id）。
 * 默认实现通过反射兼容队友 B 的任意 Spring Security Authentication / UserPrincipal / Jwt，
 * B 也可直接注册自定义 CurrentUserProvider Bean 覆盖本实现。
 */
public interface CurrentUserProvider {

    UUID DEMO_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    UUID requireCurrentUserId();

    class DefaultCurrentUserProvider implements CurrentUserProvider {

        private final AiProperties properties;

        public DefaultCurrentUserProvider(AiProperties properties) {
            this.properties = properties;
        }

        @Override
        public UUID requireCurrentUserId() {
            UUID fromSecurity = extractFromSpringSecurity();
            if (fromSecurity != null) {
                return fromSecurity;
            }
            if (properties.isAllowAnonymousDemo()) {
                return DEMO_USER_ID;
            }
            throw new AiException(AiErrorCode.AUTH_TOKEN_EXPIRED, "Authentication required");
        }

        private UUID extractFromSpringSecurity() {
            try {
                Class<?> holderClass = Class.forName("org.springframework.security.core.context.SecurityContextHolder");
                Object context = holderClass.getMethod("getContext").invoke(null);
                if (context == null) {
                    return null;
                }
                Object auth = context.getClass().getMethod("getAuthentication").invoke(context);
                if (auth == null) {
                    return null;
                }
                Boolean authenticated = (Boolean) auth.getClass().getMethod("isAuthenticated").invoke(auth);
                if (Boolean.FALSE.equals(authenticated)) {
                    return null;
                }
                Object principal = auth.getClass().getMethod("getPrincipal").invoke(auth);
                UUID parsed = tryParsePrincipal(principal);
                if (parsed != null) {
                    return parsed;
                }
                Object name = auth.getClass().getMethod("getName").invoke(auth);
                return tryParseUuidString(name);
            } catch (ClassNotFoundException e) {
                return null;
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        private UUID tryParsePrincipal(Object principal) {
            if (principal == null || "anonymousUser".equals(principal)) {
                return null;
            }
            if (principal instanceof UUID uuid) {
                return uuid;
            }
            if (principal instanceof String s) {
                return tryParseUuidString(s);
            }
            for (String getter : new String[]{"getId", "getUserId", "getSubject", "getUsername"}) {
                try {
                    Method m = principal.getClass().getMethod(getter);
                    Object val = m.invoke(principal);
                    if (val instanceof UUID u) {
                        return u;
                    }
                    UUID parsed = tryParseUuidString(val);
                    if (parsed != null) {
                        return parsed;
                    }
                } catch (ReflectiveOperationException ignored) {
                    // try next candidate getter
                }
            }
            return null;
        }

        private UUID tryParseUuidString(Object val) {
            if (val == null) {
                return null;
            }
            try {
                return UUID.fromString(String.valueOf(val).trim());
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
