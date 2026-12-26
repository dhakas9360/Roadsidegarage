package com.example.Garage.Dto;

import jakarta.validation.Valid;

/** Where to take the vehicle: a garage in the app (garageId) or any other place. faultTypeId: what's wrong, when known. */
public record TowDestinationRequest(Long garageId, @Valid TowPlace place, Long faultTypeId) {
}
