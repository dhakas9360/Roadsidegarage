package com.example.Garage.Dto;

import com.example.Garage.Model.Garage;

/** A garage the vehicle could be towed to: how far, what the tow costs, and its price for the repair (null = none listed). */
public record TowGarageOption(Garage garage, double km, double towPrice, Double repairPrice) {
}
