package com.ticketera.identidad.auth;

import java.util.List;

public record UserSummaryResponse(String userId, String email, List<String> roles) {
}
