package com.ticketera.identidad.auth;

import java.util.List;

public record UserRolesResponse(String userId, List<String> roles) {
}
