package com.example.Garage.Dto;

public record AdminGarageResponse(Long id, String name, String address, Long ownerUserId, String ownerUsername,
                                  String ownerPhone, long technicians, long pricedServices, long totalBookings,
                                  long activeBookings, long completedBookings, Double rating, Integer ratingCount,
                                  Integer dailyCapacity, boolean suspended) {}
