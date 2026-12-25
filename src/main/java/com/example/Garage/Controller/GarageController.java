package com.example.Garage.Controller;

import com.example.Garage.Dto.GarageRequest;
import com.example.Garage.Dto.NearbyGarageResponse;
import com.example.Garage.Model.Garage;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.service.CurrentUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/garages")
@RequiredArgsConstructor
public class GarageController {

    private final GarageRepo garageRepo;
    private final com.example.Garage.service.GarageSearchService garageSearch;
    private final CurrentUserService currentUserService;

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<?> createGarage(@Valid @RequestBody GarageRequest request) {
        Garage garage = new Garage();
        garage.setOwnerUserId(currentUserService.getCurrentUserId());
        garage.setName(request.getName());
        garage.setAddress(request.getAddress());
        garage.setLatitude(request.getLatitude());
        garage.setLongitude(request.getLongitude());
        garage.setDailyCapacity(request.getDailyCapacity());
        return ResponseEntity.ok(garageRepo.save(garage));
    }

    /**
     * For technicians looking for the garage they work at: matches name or address, at most 50 (X-Has-More
     * says when to search more precisely). Suspended garages are only visible to their owner (/my) and admins.
     */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Garage>> listGarages(@RequestParam(required = false) String q) {
        return garageSearch.byName(q).toResponse();
    }

    @GetMapping("/my")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<List<Garage>> myGarages() {
        return ResponseEntity.ok(garageRepo.findByOwnerUserId(currentUserService.getCurrentUserId()));
    }

    /**
     * The nearest garages (at most 100) within radiusKm. If faultTypeId and vehicleTypeId are both supplied,
     * only garages that price that fault for that vehicle type are returned, with their price.
     */
    @GetMapping("/nearby")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<NearbyGarageResponse>> nearby(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "50") double radiusKm,
            @RequestParam(required = false) Long faultTypeId,
            @RequestParam(required = false) Long vehicleTypeId) {
        return ResponseEntity.ok(garageSearch.nearby(lat, lng, radiusKm, faultTypeId, vehicleTypeId));
    }

}
