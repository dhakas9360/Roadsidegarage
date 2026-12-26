package com.example.Garage.Controller;

import com.example.Garage.Dto.CompleteJobRequest;
import com.example.Garage.Dto.LocationUpdateRequest;
import com.example.Garage.Model.Booking;
import com.example.Garage.Repository.BookingRepo;
import com.example.Garage.service.BookingContactEnricher;
import com.example.Garage.service.CurrentUserService;
import com.example.Garage.service.JobService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/jobs")
@RequiredArgsConstructor
public class JobController {

    private final BookingRepo bookingRepo;
    private final JobService jobService;
    private final com.example.Garage.service.BookingService bookingService;
    private final CurrentUserService currentUserService;
    private final BookingContactEnricher contactEnricher;
    private final com.example.Garage.service.BookingListService bookingLists;

    /** All active jobs plus the newest finished ones; ?before=<id> continues through the finished ones. */
    @GetMapping("/assigned")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<List<Booking>> myAssignedJobs(@RequestParam(required = false) Long before,
                                                        @RequestParam(required = false) Integer size) {
        var technician = jobService.getTechnicianForUser(currentUserService.getCurrentUserId());
        var page = bookingLists.ofTechnician(technician.getId(), before, size);
        contactEnricher.revealGaragePhones(page.items());
        return page.toResponse();
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public com.example.Garage.Dto.BookingSummary mySummary() {
        var technician = jobService.getTechnicianForUser(currentUserService.getCurrentUserId());
        return com.example.Garage.Dto.BookingSummary.of(bookingRepo.summaryOfTechnician(technician.getId()), null);
    }

    /** ASSIGNED -> EN_ROUTE ("I'm on my way"); the customer can then track the technician live. */
    @PatchMapping("/{id}/depart")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> departJob(@PathVariable Long id) {
        return ResponseEntity.ok(contactEnricher.enrich(jobService.departJob(id, currentUserService.getCurrentUserId())));
    }

    /** ASSIGNED / EN_ROUTE -> IN_PROGRESS ("arrived, starting work"). */
    @PatchMapping("/{id}/accept")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> acceptJob(@PathVariable Long id) {
        return ResponseEntity.ok(contactEnricher.enrich(jobService.acceptJob(id, currentUserService.getCurrentUserId())));
    }

    /** It can't be fixed at the roadside: closes this visit without a charge, and tells the customer to get a tow truck. */
    @PatchMapping("/{id}/needs-tow")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> needsTow(@PathVariable Long id) {
        return ResponseEntity.ok(contactEnricher.enrich(bookingService.closeAsNeedsTow(id, currentUserService.getCurrentUserId())));
    }

    /** IN_PROGRESS -> COMPLETED; requires the customer's 4-digit completion code. */
    @PatchMapping("/{id}/complete")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> completeJob(@PathVariable Long id, @Valid @RequestBody CompleteJobRequest request) {
        return ResponseEntity.ok(contactEnricher.enrich(jobService.completeJob(id, currentUserService.getCurrentUserId(), request.getCode())));
    }

    /** The technician app reports its GPS position here every few seconds while on a job. */
    @PutMapping("/location")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_MEMBER')")
    public ResponseEntity<?> updateLocation(@Valid @RequestBody LocationUpdateRequest request) {
        var member = jobService.updateLocation(currentUserService.getCurrentUserId(), request.getLatitude(), request.getLongitude());
        return ResponseEntity.ok(Map.of("latitude", member.getLatitude(), "longitude", member.getLongitude(),
                "updatedAt", member.getLocationUpdatedAt().toString()));
    }
}
