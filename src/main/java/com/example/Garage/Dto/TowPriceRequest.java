package com.example.Garage.Dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record TowPriceRequest(@NotNull Long vehicleTypeId,
                              @NotNull @Positive Double basePrice,
                              @NotNull @PositiveOrZero Double includedKm,
                              @NotNull @PositiveOrZero Double perKm) {
}
