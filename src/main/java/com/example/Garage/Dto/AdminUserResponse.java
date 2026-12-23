package com.example.Garage.Dto;

import java.time.LocalDateTime;
import java.util.List;

/** One account as an admin sees it. Never includes the password hash. */
public record AdminUserResponse(Long id, String username, String email, String phone, List<String> roles,
                                boolean enabled, LocalDateTime createdAt, LocalDateTime lastLoginAt, String detail) {}
