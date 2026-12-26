package com.example.Garage.Controller;

import com.example.Garage.Dto.TowPriceRequest;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageTowPrice;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.Repository.GarageTowPriceRepo;
import com.example.Garage.Repository.VehicleTypeRepo;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.ResourceNotFoundException;
import com.example.Garage.service.CurrentUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** What a garage charges for towing, per type of vehicle. Tows already booked keep the rate they were booked at. */
@RestController
@RequestMapping("/api/garages/{garageId}/tow-prices")
@RequiredArgsConstructor
public class GarageTowPriceController {
    private final GarageTowPriceRepo towPriceRepo;
    private final GarageRepo garageRepo;
    private final VehicleTypeRepo vehicleTypeRepo;
    private final CurrentUserService currentUserService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<GarageTowPrice> list(@PathVariable Long garageId) {
        return towPriceRepo.findByGarage_IdOrderByVehicleType_Id(garageId);
    }

    @PutMapping
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public GarageTowPrice set(@PathVariable Long garageId, @Valid @RequestBody TowPriceRequest request) {
        Garage garage = ownGarage(garageId);
        GarageTowPrice price = towPriceRepo.findByGarage_IdAndVehicleType_Id(garageId, request.vehicleTypeId()).orElseGet(GarageTowPrice::new);
        price.setGarage(garage);
        price.setVehicleType(vehicleTypeRepo.findById(request.vehicleTypeId()).orElseThrow(() -> new ResourceNotFoundException("Vehicle type not found")));
        price.setBasePrice(request.basePrice());
        price.setIncludedKm(request.includedKm());
        price.setPerKm(request.perKm());
        return towPriceRepo.save(price);
    }

    /** Stop towing this type of vehicle. */
    @DeleteMapping("/{vehicleTypeId}")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<Void> remove(@PathVariable Long garageId, @PathVariable Long vehicleTypeId) {
        ownGarage(garageId);
        towPriceRepo.findByGarage_IdAndVehicleType_Id(garageId, vehicleTypeId).ifPresent(towPriceRepo::delete);
        return ResponseEntity.noContent().build();
    }

    private Garage ownGarage(Long garageId) {
        Garage garage = garageRepo.findById(garageId).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (!currentUserService.getCurrentUserId().equals(garage.getOwnerUserId())) throw new ForbiddenActionException("You do not own this garage");
        return garage;
    }
}
