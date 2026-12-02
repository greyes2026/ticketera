package com.ticketera.identidad.auth;

import java.util.List;

public record RegisterResponse(String userId, String email, List<String> roles) {
}
