package com.ticketera.identidad.auth;

public record LoginResponse(String accessToken, String tokenType, long expiresIn) {
}
