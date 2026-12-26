package com.example.Garage.Dto;

/**
 * A vehicle that is being towed to a garage, as its owner sees it. The customer's name, phone and location aren't
 * part of it: those come with the repair booking, once the vehicle is there.
 */
public record IncomingTowResponse(Long bookingId, int proposal, String vehicleType, String vehicleModel, String licensePlate,
                                  String faultType, Double repairPrice, Double km, String towedBy,
                                  boolean garageAgreed, boolean customerAgreed, boolean onTheTruck,
                                  String driverName, String driverPhone) {
}
