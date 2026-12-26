package com.example.Garage.Controller;

import com.example.Garage.Dto.*;
import com.example.Garage.Model.Booking;
import com.example.Garage.service.BookingContactEnricher;
import com.example.Garage.service.CurrentUserService;
import com.example.Garage.service.TowService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Towing: see TowService for how it works. The id in every path is the tow's booking id. */
@RestController
@RequestMapping("/api/tows")
@RequiredArgsConstructor
public class TowController {
    private final TowService towService;
    private final CurrentUserService currentUserService;
    private final BookingContactEnricher contactEnricher;

    /** Garages that can send a tow truck for this type of vehicle; with a destination, also what it would cost. */
    @GetMapping("/nearby")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public List<TowOfferResponse> nearby(@RequestParam double lat, @RequestParam double lng, @RequestParam(defaultValue = "50") double radiusKm,
                                         @RequestParam Long vehicleTypeId, @RequestParam(required = false) Double dropLat,
                                         @RequestParam(required = false) Double dropLng) {
        return towService.nearby(lat, lng, radiusKm, vehicleTypeId, dropLat, dropLng);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public ResponseEntity<Booking> request(@Valid @RequestBody TowRequest request) {
        return booking(towService.request(request, me()));
    }

    /** Garages the vehicle could go to, for the customer and the driver. */
    @GetMapping("/{id}/garages")
    @PreAuthorize("hasAuthority('ROLE_USER') or hasAuthority('ROLE_GARAGE_MEMBER')")
    public List<TowGarageOption> garages(@PathVariable Long id, @RequestParam(required = false) Long faultTypeId) {
        return towService.garageOptions(id, me(), faultTypeId);
    }

    /** From the driver it's a suggestion the customer has to agree to; from the customer it's their decision. */
    @PutMapping("/{id}/destination")
    @PreAuthorize("hasAuthority('ROLE_USER') or hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<Booking> destination(@PathVariable Long id, @Valid @RequestBody TowDestinationRequest request) {
        return booking(towService.chooseDestination(id, me(), request));
    }

    /** proposal: the one that was on screen, so a suggestion that changed meanwhile isn't agreed to by accident. */
    @PatchMapping("/{id}/agree")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public ResponseEntity<Booking> agree(@PathVariable Long id, @RequestParam int proposal) {
        return booking(towService.agree(id, me(), proposal));
    }

    /** The owner of the garage it would go to says yes or no. */
    @PatchMapping("/{id}/garage-answer")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<Void> garageAnswer(@PathVariable Long id, @RequestParam int proposal, @RequestParam boolean accept) {
        towService.answerAsGarage(id, me(), proposal, accept);
        return ResponseEntity.noContent().build();
    }

    /** The driver has the vehicle on the truck and leaves. */
    @PatchMapping("/{id}/load")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<Booking> load(@PathVariable Long id) {
        return booking(towService.loadVehicle(id, me()));
    }

    /** Vehicles on their way to one of the owner's garages, or that a driver is asking about. */
    @GetMapping("/incoming")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public List<IncomingTowResponse> incoming(@RequestParam Long garageId) {
        return towService.incoming(garageId, me());
    }

    private Long me() {
        return currentUserService.getCurrentUserId();
    }

    private ResponseEntity<Booking> booking(Booking booking) {
        return ResponseEntity.ok(contactEnricher.enrich(booking));
    }
}
