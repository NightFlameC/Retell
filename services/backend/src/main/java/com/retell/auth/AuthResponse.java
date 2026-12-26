package com.retell.auth;

public record AuthResponse(String accessToken, String tokenType, UserView user) {}
