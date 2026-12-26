package com.example.Garage.Dto;

import com.example.Garage.Model.Garage;

/**
 * A garage that can send a tow truck. km and price are only there when the destination is already known.
 * driverFree = false: every tow driver is busy or offline, so the customer would have to wait.
 */
public record TowOfferResponse(Garage garage, double distanceKm, double basePrice, double includedKm, double perKm,
                               boolean driverFree, Double km, Double price) {
}
