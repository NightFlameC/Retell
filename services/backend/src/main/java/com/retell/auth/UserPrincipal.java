package com.retell.auth;

import java.util.UUID;

public record UserPrincipal(UUID id, String email) {}
