package com.example.Garage.Dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * A customer asking for a tow truck. faultTypeId is null when nobody knows what's wrong yet; destination is
 * null when the driver should suggest a garage.
 */
public record TowRequest(
        @NotNull Long garageId,
        @NotNull Long vehicleId,
        Long faultTypeId,
        @NotNull LocalDate appointmentDate,
        @NotBlank @Size(max = 255) String serviceAddress,
        // needed to work out the distance, and so the price
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double serviceLatitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double serviceLongitude,
        @Valid TowPlace destination) {
}
