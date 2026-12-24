package com.example.Garage.Dto;

import jakarta.validation.constraints.NotNull;

public record SetSuspendedRequest(@NotNull(message = "suspended is required") Boolean suspended) {}
