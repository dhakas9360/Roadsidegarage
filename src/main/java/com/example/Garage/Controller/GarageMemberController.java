package com.example.Garage.Controller;

import com.example.Garage.Dto.GarageJoinRequest;
import com.example.Garage.Dto.GarageMemberRequest;
import com.example.Garage.Dto.UserSummaryResponse;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import com.example.Garage.Model.Role;
import com.example.Garage.Model.User;
import com.example.Garage.Repository.GarageMemberRepo;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.Repository.UserRepository;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.ResourceNotFoundException;
import com.example.Garage.service.BookingService;
import com.example.Garage.service.CurrentUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/garage-members")
@RequiredArgsConstructor
public class GarageMemberController {

    private final GarageMemberRepo garageMemberRepo;
    private final GarageRepo garageRepo;
    private final UserRepository userRepository;
    private final CurrentUserService currentUserService;
    private final BookingService bookingService;
    private final com.example.Garage.service.GarageTeamService garageTeam;
    private final com.example.Garage.service.BookingContactEnricher contactEnricher;

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<?> addTechnician(@Valid @RequestBody GarageMemberRequest request) {
        Garage garage = garageRepo.findById(request.getGarageId())
                .orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (!garage.getOwnerUserId().equals(currentUserService.getCurrentUserId())) {
            throw new ForbiddenActionException("You do not own this garage");
        }

        var user = userRepository.findById(request.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        boolean isGarageMember = user.getRoles().stream().map(Role::getName).anyMatch("ROLE_GARAGE_MEMBER"::equals);
        if (!isGarageMember) {
            throw new ForbiddenActionException("Target user does not have the ROLE_GARAGE_MEMBER role");
        }
        if (garageMemberRepo.findByUserId(user.getId()).isPresent()) {
            return ResponseEntity.badRequest().body("This user is already a technician");
        }

        return ResponseEntity.ok(reload(garageTeam.addByOwner(garage, user.getId(), request.getLatitude(), request.getLongitude())));
    }

    /** Only a request: the technician gets no jobs until the garage's owner approves them. */
    @PostMapping("/join")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<GarageMember> joinGarage(@Valid @RequestBody GarageJoinRequest request) {
        return ResponseEntity.ok(garageTeam.requestToJoin(currentUserService.getCurrentUser(), request.getGarageId(),
                request.getLatitude(), request.getLongitude()));
    }

    @PatchMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<GarageMember> approve(@PathVariable Long id) {
        return ResponseEntity.ok(reload(garageTeam.approve(id, currentUserService.getCurrentUserId())));
    }

    /** Lets a technician drive the tow truck, or not any more. Only tow drivers get towing jobs. */
    @PatchMapping("/{id}/tow-driver")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<GarageMember> setTowDriver(@PathVariable Long id, @RequestParam boolean canTow) {
        return ResponseEntity.ok(reload(garageTeam.setTowDriver(id, currentUserService.getCurrentUserId(), canTow)));
    }

    /** Decline a request to join. */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<Void> decline(@PathVariable Long id) {
        garageTeam.decline(id, currentUserService.getCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    /** Take back your own request to join. */
    @DeleteMapping("/me")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<Void> withdraw() {
        garageTeam.withdraw(currentUserService.getCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    /** Re-reads a member so the response reflects activeJobs changed by auto-dispatch. */
    private GarageMember reload(GarageMember member) {
        return garageMemberRepo.findById(member.getId()).orElse(member);
    }

    @GetMapping("/available-technicians")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<List<UserSummaryResponse>> availableTechnicians() {
        return ResponseEntity.ok(userRepository.findTechniciansWithoutGarage(org.springframework.data.domain.Limit.of(200)).stream()
                .map(u -> new UserSummaryResponse(u.getId(), u.getUsername()))
                .collect(Collectors.toList()));
    }

    /** The team, and requests to join (approved = false), with phone numbers: for the garage's owner only. */
    @GetMapping("/garage/{garageId}")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<List<GarageMember>> listByGarage(@PathVariable Long garageId) {
        Garage garage = garageRepo.findById(garageId).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (!currentUserService.getCurrentUserId().equals(garage.getOwnerUserId())) {
            throw new ForbiddenActionException("You do not own this garage");
        }
        return ResponseEntity.ok(contactEnricher.enrichMembers(garageMemberRepo.findByGarage_Id(garageId)));
    }

    @GetMapping("/me")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> myProfile() {
        GarageMember member = garageMemberRepo.findByUserId(currentUserService.getCurrentUserId())
                .orElseThrow(() -> new ResourceNotFoundException("No technician profile found for this account"));
        contactEnricher.enrichMembers(List.of(member));
        return ResponseEntity.ok(member);
    }

    @PatchMapping("/me/availability")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> setAvailability(@RequestParam boolean available) {
        // done inside one locked transaction: coming back online also picks up bookings that queued meanwhile
        GarageMember saved = bookingService.setTechnicianAvailability(currentUserService.getCurrentUserId(), available);
        return ResponseEntity.ok(reload(saved));
    }
}
