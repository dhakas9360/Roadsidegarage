package com.example.Garage.Dto;

import jakarta.validation.constraints.NotNull;

public record SetEnabledRequest(@NotNull(message = "enabled is required") Boolean enabled) {}
